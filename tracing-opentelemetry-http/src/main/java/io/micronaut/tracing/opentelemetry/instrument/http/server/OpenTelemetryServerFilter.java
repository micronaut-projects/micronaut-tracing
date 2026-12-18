/*
 * Copyright 2017-2022 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.tracing.opentelemetry.instrument.http.server;

import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.order.Ordered;
import io.micronaut.core.propagation.MutablePropagatedContext;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.core.propagation.PropagatedContextElement;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpRequestWrapper;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.ServerHttpRequest;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.http.annotation.ResponseFilter;
import io.micronaut.http.annotation.ServerFilter;
import io.micronaut.http.filter.FilterContinuation;
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext;
import io.micronaut.tracing.opentelemetry.instrument.http.AbstractOpenTelemetryFilter;
import io.micronaut.tracing.opentelemetry.instrument.util.OpenTelemetryExclusionsConfiguration;
import io.micronaut.web.router.RouteAttributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.ContextKey;
import io.opentelemetry.instrumentation.api.instrumenter.Instrumenter;
import io.opentelemetry.instrumentation.api.internal.SpanKey;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import org.jspecify.annotations.Nullable;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Mono;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Objects;

import static io.micronaut.http.filter.ServerFilterPhase.TRACING;

/**
 * An HTTP server instrumentation filter that uses Open Telemetry.
 * <p>
 * One filter in the {@link io.micronaut.http.filter.ServerFilterPhase#TRACING TRACING} phase, with two hooks:
 * <ul>
 *     <li>{@link #startSpan}, an around request filter, starts the server span and propagates it to the
 *     downstream filters (request and response) and to the route. It ends the span when the request is
 *     cancelled or the downstream fails. The span is propagated around the continuation rather than added to
 *     the {@link MutablePropagatedContext} of this filter: the filter runner reapplies a mutated context when
 *     the result of an around filter completes, which would drop the context elements added by the request
 *     filters ordered after this one before their response filters run.</li>
 *     <li>{@link #endSpan}, a response filter, ends the span with the response. A filter continuation
 *     yields the response once the route produced it, before any response filter runs, so the span is ended
 *     by the response filter of this filter, which runs after the response filters ordered after it (such
 *     as user filters at {@code TRACING.after()}, see #816). For a publisher body, it defers the end
 *     until the final write if the server supports response completion callbacks.</li>
 * </ul>
 * The span is ended exactly once, whichever hook ends it.
 *
 * @author Nemanja Mikic
 * @since 4.2.0
 */
@Internal
@ServerFilter(AbstractOpenTelemetryFilter.SERVER_PATH)
@Requires(beans = Tracer.class)
public final class OpenTelemetryServerFilter extends AbstractOpenTelemetryFilter implements Ordered {

    /**
     * The request attribute holding the OpenTelemetry {@link Context} of the server span of a WebSocket upgrade
     * request, kept after the span ended, or of the server span of an upstream instrumentation, such as the one of a
     * servlet container, when that one owns the server span of the request: the spans of the WebSocket handlers of
     * the session are its children or are linked to it.
     */
    public static final String WEBSOCKET_UPGRADE_CONTEXT = OpenTelemetryServerFilter.class.getName() + "-websocket-upgrade";

    /**
     * The request attribute holding the server span until it is ended. If the filter chain runs again for
     * the same request in the meantime (e.g. an error raised by the server while the route still runs), no
     * second span is started. Once the span is ended, a new pass starts a new span.
     */
    static final String SPAN = OpenTelemetryServerFilter.class.getName() + "-span";

    private static final String WEBSOCKET = "websocket";
    /**
     * Marks the contexts derived from a server span started by this filter.
     */
    private static final ContextKey<Boolean> MICRONAUT_SERVER_CONTEXT = ContextKey.named(OpenTelemetryServerFilter.class.getName() + "-server-context");

    private final Instrumenter<HttpRequest<?>, Object> instrumenter;
    @Nullable
    private final ManagementEndpointExclusions managementEndpoints;

    /**
     * @param exclusionsConfig The {@link OpenTelemetryExclusionsConfiguration}
     * @param instrumenter     The {@link OpenTelemetryHttpServerConfig}
     * @deprecated The management endpoints are not excluded, use the injected constructor
     */
    @Deprecated(since = "8.4.0")
    public OpenTelemetryServerFilter(@Nullable OpenTelemetryExclusionsConfiguration exclusionsConfig,
                                     @Named("micronautHttpServerTelemetryInstrumenter") Instrumenter<HttpRequest<?>, Object> instrumenter) {
        this(exclusionsConfig, (ManagementEndpointExclusions) null, instrumenter);
    }

    /**
     * @param exclusionsConfig    The {@link OpenTelemetryExclusionsConfiguration}
     * @param managementEndpoints The management endpoints excluded from the tracing
     * @param instrumenter        The {@link OpenTelemetryHttpServerConfig}
     */
    @Inject
    OpenTelemetryServerFilter(@Nullable OpenTelemetryExclusionsConfiguration exclusionsConfig,
                              @Nullable ManagementEndpointExclusions managementEndpoints,
                              @Named("micronautHttpServerTelemetryInstrumenter") Instrumenter<HttpRequest<?>, Object> instrumenter) {
        super(exclusionsConfig == null ? null : exclusionsConfig.exclusionTest());
        this.instrumenter = instrumenter;
        this.managementEndpoints = managementEndpoints;
    }

    @Override
    public int getOrder() {
        return TRACING.order();
    }

    /**
     * Starts the server span.
     *
     * @param request           The request
     * @param propagatedContext The propagated context of the downstream
     * @param continuation      The continuation
     * @return The response publisher
     */
    @RequestFilter
    public Publisher<HttpResponse<?>> startSpan(HttpRequest<?> request,
                                                MutablePropagatedContext propagatedContext,
                                                FilterContinuation<Publisher<HttpResponse<?>>> continuation) {
        if (shouldExclude(request.getPath())
            || managementEndpoints != null && managementEndpoints.isExcluded(request)) {
            return continuation.proceed();
        }
        if (request.getAttribute(SPAN).orElse(null) instanceof ServerSpan inFlight) {
            // the chain runs again for the request (e.g. an error raised while the route still runs): the
            // error handler and its filters are traced by the span already in flight
            return propagate(propagatedContext, inFlight, continuation);
        }

        Context parentContext = parentContext(propagatedContext);
        if (!instrumenter.shouldStart(parentContext, request)) {
            Context upstreamServerContext = upstreamServerContext(parentContext);
            if (upstreamServerContext != null && isWebSocketUpgrade(request)) {
                // an upstream instrumentation owns the server span: the WebSocket handlers are traced against it
                request.setAttribute(WEBSOCKET_UPGRADE_CONTEXT, upstreamServerContext);
            }
            return continuation.proceed();
        }

        Context context = instrumenter.start(parentContext, request);
        ServerSpan span = new ServerSpan(instrumenter, request, context);
        request.setAttribute(SPAN, span);
        if (isWebSocketUpgrade(request)) {
            request.setAttribute(WEBSOCKET_UPGRADE_CONTEXT, context);
        }
        // A reactive continuation rather than a CompletionStage one: the subscription reports a cancellation
        // (e.g. the client disconnected before the response), which ends the span when no response was
        // emitted, while a stage continuation does not observe that the response is no longer awaited.
        return Mono.from(propagate(propagatedContext, span, continuation))
            .doOnNext(span::responded)
            .doOnError(span::failed)
            .doOnCancel(span::cancelled);
    }

    /**
     * Proceeds with the given span propagated to the downstream. The continuation reads the current propagated
     * context when the {@link MutablePropagatedContext} of this filter is unchanged.
     *
     * @param propagatedContext The propagated context of the filter
     * @param span              The server span
     * @param continuation      The continuation
     * @return The response publisher
     */
    private static Publisher<HttpResponse<?>> propagate(MutablePropagatedContext propagatedContext,
                                                        ServerSpan span,
                                                        FilterContinuation<Publisher<HttpResponse<?>>> continuation) {
        // the marker tells a context leaked from this span (see parentContext) from a context of an upstream
        // instrumentation
        return propagatedContext.getContext()
            .plus(new OpenTelemetryPropagationContext(span.context.with(MICRONAUT_SERVER_CONTEXT, Boolean.TRUE)))
            // for the response filter, when a filter ordered after this one replaced the request
            .plus(span)
            .propagate(continuation::proceed);
    }

    /**
     * Ends the server span with the response. The span is looked up in the propagated context when a filter
     * ordered after this one replaced the request.
     *
     * @param request           The request
     * @param response          The response
     * @param propagatedContext The propagated context of the request
     */
    @ResponseFilter
    public void endSpan(HttpRequest<?> request, HttpResponse<?> response, MutablePropagatedContext propagatedContext) {
        ServerSpan span = request.getAttribute(SPAN).orElse(null) instanceof ServerSpan s
            ? s
            : findPropagated(propagatedContext);
        if (span != null) {
            span.end(request, response);
        }
    }

    @Nullable
    private static ServerSpan findPropagated(MutablePropagatedContext propagatedContext) {
        ServerSpan span = propagatedContext.getContext().findOrNull(ServerSpan.class);
        return span != null ? span : PropagatedContext.getOrEmpty().findOrNull(ServerSpan.class);
    }

    private static boolean isWebSocketUpgrade(HttpRequest<?> request) {
        return WEBSOCKET.equalsIgnoreCase(request.getHeaders().get(HttpHeaders.UPGRADE));
    }

    /**
     * The context of the HTTP server span of an upstream instrumentation, the span that suppresses the one of this
     * filter, also when one of its child spans is current.
     *
     * @param parentContext The parent context of the server span
     * @return the context with the upstream server span current, or {@code null} if there is none
     */
    @Nullable
    private static Context upstreamServerContext(Context parentContext) {
        Span serverSpan = SpanKey.HTTP_SERVER.fromContextOrNull(parentContext);
        return serverSpan != null && serverSpan.getSpanContext().isValid() ? parentContext.with(serverSpan) : null;
    }

    /**
     * Resolves the parent context of the server span. A context propagated by Micronaut comes first. Otherwise
     * the thread-local {@link Context#current()} is used, so that a server span started by an upstream
     * instrumentation (for example the OpenTelemetry instrumentation of a servlet container) for this request
     * suppresses a second one, unless it derives from a server span of this filter: a scope opened with
     * {@code Span.makeCurrent()} by a previous request and closed on another thread (e.g. after a Reactor
     * boundary) leaves that request's context current on the event-loop thread, and using it would suppress or
     * wrongly parent the next server span (see issue #475). A remote parent is still extracted from the request
     * headers by the instrumenter.
     *
     * @param propagatedContext The propagated context of the request
     * @return the parent context
     */
    private static Context parentContext(MutablePropagatedContext propagatedContext) {
        OpenTelemetryPropagationContext element = propagatedContext.getContext().findOrNull(OpenTelemetryPropagationContext.class);
        if (element != null) {
            return element.context();
        }
        Context current = Context.current();
        return current.get(MICRONAUT_SERVER_CONTEXT) == null ? current : Context.root();
    }

    /**
     * A server span, ended exactly once with the response and any route or write failure.
     * If the downstream fails before producing a response, the span records the failure.
     * Cancellation before a response leaves the status unset.
     */
    static final class ServerSpan implements PropagatedContextElement {

        private static final VarHandle ENDED_HANDLE;
        private static final VarHandle PENDING_RESPONSE;

        static {
            try {
                ENDED_HANDLE = MethodHandles.lookup().findVarHandle(ServerSpan.class, "ended", boolean.class);
                PENDING_RESPONSE = MethodHandles.lookup().findVarHandle(ServerSpan.class, "pendingResponse", PendingResponse.class);
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        private final Instrumenter<HttpRequest<?>, Object> instrumenter;
        private final HttpRequest<?> request;
        private final Context context;
        @SuppressWarnings("unused") // accessed through ENDED_HANDLE
        private volatile boolean ended;
        private volatile boolean responded;
        @SuppressWarnings("unused") // accessed through PENDING_RESPONSE
        private @Nullable PendingResponse pendingResponse;

        ServerSpan(Instrumenter<HttpRequest<?>, Object> instrumenter, HttpRequest<?> request, Context context) {
            this.instrumenter = instrumenter;
            this.request = request;
            this.context = context;
        }

        /**
         * The downstream produced the response: the span is left to the response filter, also if the
         * subscriber cancels afterwards.
         *
         * @param response The response
         */
        void responded(HttpResponse<?> response) {
            responded = true;
        }

        /**
         * Ends the span when the downstream fails.
         *
         * @param error The failure
         */
        void failed(Throwable error) {
            responded = true;
            if (tryEnd()) {
                // the instrumenter records the exception and the status, through the configured
                // ErrorCauseExtractor and SpanStatusExtractor
                instrumenter.end(context, request, null, error);
            }
        }

        /**
         * Ends the span when the request is cancelled (e.g. the client disconnected) before a response was
         * produced, because the response filter that normally ends it will not run.
         */
        void cancelled() {
            if (!responded && tryEnd()) {
                instrumenter.end(context, request, null, null);
            }
        }

        /**
         * Ends the span with the response. A publisher body is still to be written when the
         * response filter runs. The completion callback also covers a disconnect before subscription.
         *
         * @param effectiveRequest the request of the response filter: the replacement when a filter ordered after
         *                         this one replaced the request, so the end of the span sees its attributes; the
         *                         original request still holds the span attribute removed by {@link #tryEnd()}
         * @param response         the response
         */
        void end(HttpRequest<?> effectiveRequest, HttpResponse<?> response) {
            if (pendingResponse() == null && !(response.getBody().orElse(null) instanceof Publisher<?>)) {
                finish(effectiveRequest, response, null);
                return;
            }
            // A write error can run the response filters again with a replacement response. The
            // first pass registers the callback, and each later pass updates what it will report.
            if (PENDING_RESPONSE.getAndSet(this, new PendingResponse(effectiveRequest, response)) != null) {
                return;
            }
            for (HttpRequest<?> layer : HttpRequestWrapper.unwrap(request)) {
                if (layer instanceof ServerHttpRequest<?> serverRequest && serverRequest.whenResponseCompleted(this::finishPending)) {
                    return;
                }
            }
            finishPending(null);
        }

        private void finishPending(@Nullable Throwable failure) {
            PendingResponse pending = Objects.requireNonNull(pendingResponse());
            finish(pending.request(), pending.response(), failure);
        }

        private @Nullable PendingResponse pendingResponse() {
            return (PendingResponse) PENDING_RESPONSE.getVolatile(this);
        }

        private void finish(HttpRequest<?> effectiveRequest, HttpResponse<?> response, @Nullable Throwable failure) {
            if (tryEnd()) {
                instrumenter.end(context, effectiveRequest, response,
                    failure != null ? failure : RouteAttributes.getException(response).orElse(null));
            }
        }

        private boolean tryEnd() {
            if (ENDED_HANDLE.compareAndSet(this, false, true)) {
                // ended: if the filter runs again for this request, it starts a new span
                request.removeAttribute(SPAN, ServerSpan.class);
                return true;
            }
            return false;
        }

        private record PendingResponse(HttpRequest<?> request, HttpResponse<?> response) {
        }
    }
}
