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
package io.micronaut.tracing.opentracing.instrument.http;

import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MutableHttpHeaders;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.annotation.Filter;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.http.filter.ClientFilterChain;
import io.micronaut.http.filter.HttpClientFilter;
import io.opentracing.Span;
import io.opentracing.SpanContext;
import io.opentracing.Tracer;
import io.opentracing.Tracer.SpanBuilder;
import io.opentracing.noop.NoopTracer;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicInteger;

import static io.micronaut.tracing.opentracing.instrument.http.AbstractOpenTracingFilter.CLIENT_PATH;
import static io.micronaut.tracing.opentracing.instrument.http.TraceRequestAttributes.CURRENT_SPAN;
import static io.micronaut.tracing.opentracing.instrument.http.TraceRequestAttributes.CURRENT_SPAN_CONTEXT;
import static io.opentracing.propagation.Format.Builtin.HTTP_HEADERS;
import static io.opentracing.tag.Tags.SPAN_KIND;
import static io.opentracing.tag.Tags.SPAN_KIND_CLIENT;

/**
 * An HTTP client instrumentation filter that uses Open Tracing.
 *
 * @author graemerocher
 * @since 1.0
 * @deprecated OpenTracing is archived. Use Micronaut Tracing OpenTelemetry HTTP instead. See the
 * "Migrating from OpenTracing" section of the user guide.
 */
@Deprecated(since = "8.4.0", forRemoval = true)
@Internal
@Filter(CLIENT_PATH)
@Requires(beans = Tracer.class)
@Requires(missingBeans = NoopTracer.class)
public final class OpenTracingClientFilter extends AbstractOpenTracingFilter implements HttpClientFilter {

    /**
     * Initialize the open tracing client filter with tracer and exclusion configuration.
     *
     * @param tracer            the tracer for span creation and configuring across arbitrary transports
     * @param conversionService the {@code ConversionService} instance
     * @param exclusionsConfig  The {@link TracingExclusionsConfiguration}
     */
    public OpenTracingClientFilter(Tracer tracer,
                                   ConversionService conversionService,
                                   @Nullable TracingExclusionsConfiguration exclusionsConfig) {
        super(tracer, conversionService, exclusionsConfig == null ? null : exclusionsConfig.exclusionTest());
    }

    @Override
    public Publisher<? extends HttpResponse<?>> doFilter(MutableHttpRequest<?> request,
                                                         ClientFilterChain chain) {

        if (shouldExclude(request.getPath())) {
            return chain.proceed(request);
        }

        // the parent is the span active when the request is filtered. The caller's propagated context is captured
        // with it, since the publisher can be subscribed on another thread after the caller's scope is closed.
        // Each subscription, for example a retry, is a separate attempt with its own span
        Span currentSpan = tracer.activeSpan();
        PropagatedContext callerContext = PropagatedContext.getOrEmpty();
        AtomicInteger attemptsInFlight = new AtomicInteger();
        return Mono.defer(() -> {
            // an attempt that overlaps one still in flight gets its own copy of the request, so that it does not
            // replace the trace headers and span attributes of the earlier attempt while that one is being sent
            MutableHttpRequest<?> attemptRequest = attemptsInFlight.getAndIncrement() == 0 ? request : copy(request);
            SpanContext activeContext = currentSpan == null ? null : currentSpan.context();
            SpanBuilder spanBuilder = newSpan(attemptRequest, activeContext);
            if (currentSpan != null) {
                spanBuilder.asChildOf(currentSpan);
            }
            Span span = spanBuilder.start();
            span.setTag(TAG_HTTP_CLIENT, true);
            span.setTag(SPAN_KIND.getKey(), SPAN_KIND_CLIENT);
            attemptRequest.setAttribute(CURRENT_SPAN_CONTEXT, span.context());
            attemptRequest.setAttribute(CURRENT_SPAN, span);

            PropagatedContext propagatedContext = propagationContext(callerContext, span);
            tracer.inject(span.context(), HTTP_HEADERS, new HttpHeadersTextMap(attemptRequest.getHeaders()));
            // the handlers wrap the deferred chain, so that they also see an exception thrown by chain.proceed
            return propagateOnSubscribe(propagatedContext, () -> Mono.<HttpResponse<?>>from(chain.proceed(attemptRequest)))
                .doOnNext(httpResponse -> setResponseTags(attemptRequest, httpResponse, span))
                .doOnError(throwable -> {
                    if (throwable instanceof HttpClientResponseException e) {
                        // the status only: setErrorTags logs the single error event, with the exception details
                        setStatusTags(span, e.getResponse().code());
                    }
                    setErrorTags(span, throwable);
                })
                .doFinally(signalType -> {
                    attemptsInFlight.decrementAndGet();
                    span.finish();
                });
        });
    }

    /**
     * Copies the method, URI, headers, attributes and body of the request, for an attempt that overlaps another.
     *
     * @param request The request
     * @return The copy
     */
    private static MutableHttpRequest<?> copy(MutableHttpRequest<?> request) {
        MutableHttpRequest<Object> copy = HttpRequest.create(request.getMethod(), request.getUri().toString(), request.getMethodName());
        MutableHttpHeaders headers = copy.getHeaders();
        request.getHeaders().forEach((name, values) -> values.forEach(value -> headers.add(name, value)));
        request.getAttributes().forEach(copy::setAttribute);
        request.getBody().ifPresent(copy::body);
        return copy;
    }
}
