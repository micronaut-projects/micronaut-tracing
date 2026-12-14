/*
 * Copyright 2017-2026 original authors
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
package io.micronaut.tracing.opentracing.interceptor;

import io.micronaut.aop.InterceptedMethod;
import io.micronaut.aop.InterceptorBean;
import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.async.publisher.Publishers;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.tracing.annotation.NewSpan;
import io.micronaut.tracing.opentracing.OpenTracingPropagationContext;
import io.micronaut.tracing.util.PropagatedContextPublisher;
import io.micronaut.tracing.util.TracedMethod;
import io.micronaut.tracing.util.TracedMethodCache;
import io.opentracing.Span;
import io.opentracing.Tracer;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Implements tracing logic for {@code ContinueSpan} and {@code NewSpan}
 * using the Open Tracing API.
 *
 * @author graemerocher
 * @since 1.0
 * @deprecated OpenTracing is archived. Use Micronaut Tracing OpenTelemetry instead. See the
 * "Migrating from OpenTracing" section of the user guide.
 */
@Deprecated(since = "8.4.0", forRemoval = true)
@Internal
@Singleton
@Requires(beans = Tracer.class)
@InterceptorBean(value = NewSpan.class)
public final class NewSpanTraceInterceptor extends AbstractTraceInterceptor {

    private final TracedMethodCache<NewSpanMethod> methods = new TracedMethodCache<>(this::resolve);

    /**
     * Initialize the interceptor with tracer and conversion service.
     *
     * @param tracer            for span creation and propagation across arbitrary transports
     * @param conversionService the {@code ConversionService} instance
     */
    public NewSpanTraceInterceptor(Tracer tracer, ConversionService conversionService) {
        super(tracer, conversionService);
    }

    @Override
    public @Nullable Object intercept(MethodInvocationContext<Object, Object> context) {
        NewSpanMethod method = methods.get(context);
        if (method.operationName == null) {
            return context.proceed();
        }

        Span currentSpan = tracer.activeSpan();
        Tracer.SpanBuilder builder = tracer.buildSpan(method.operationName);
        if (currentSpan != null) {
            builder.asChildOf(currentSpan);
        }

        Span span = builder.start();
        populateTags(span, method.className, method.tracedMethod, context.getParameterValues());

        return OpenTracingPropagationContext.withSpan(
                PropagatedContext.getOrEmpty(),
                tracer,
                span)
            .propagate(() -> interceptWithSpan(context, method, span));
    }

    /**
     * Completes the propagated context of the caller of a reactive method with the span active when it subscribed,
     * or with no active span, so that the span of the method is not left active while the caller consumes the
     * signals: also when the caller activated a span without propagating it.
     *
     * @param callerContext the propagated context of the caller
     * @return the propagated context of the caller, with its active span
     */
    private PropagatedContext withActiveSpan(PropagatedContext callerContext) {
        Span active = tracer.activeSpan();
        OpenTracingPropagationContext element = callerContext.findOrNull(OpenTracingPropagationContext.class);
        if (element != null && element.span() == active) {
            return callerContext;
        }
        return OpenTracingPropagationContext.withSpan(callerContext, tracer, active);
    }

    // errors such as AssertionError must finish the span too; the throwable is rethrown unchanged
    @SuppressWarnings("java:S1181")
    private @Nullable Object interceptWithSpan(MethodInvocationContext<Object, Object> context, NewSpanMethod method, Span span) {
        if (method.synchronous) {
            try {
                return context.proceed();
            } catch (Throwable e) {
                logError(span, e);
                throw e;
            } finally {
                span.finish();
            }
        }

        InterceptedMethod interceptedMethod = InterceptedMethod.of(context, conversionService);
        try {
            switch (interceptedMethod.resultType()) {
                case PUBLISHER -> {
                    // the propagated context with the span of the method, current while it is invoked
                    Publisher<?> publisher = PropagatedContextPublisher.of(interceptedMethod.interceptResultAsPublisher(),
                        PropagatedContext.getOrEmpty(), this::withActiveSpan);
                    // finish the span exactly once, on the first terminal signal (completion, error or cancellation)
                    // of the first subscription: the result can be subscribed to more than once. The span is claimed
                    // before the signal reaches the subscriber, which can subscribe again on completion
                    SpanEnd spanEnd = new SpanEnd(span);
                    if (method.single) {
                        // the signals of the source itself: doOnSuccess would finish the span on the value of a
                        // Mono that completes later, and fromDirect keeps the Mono type without cancelling the
                        // source on its value as Mono.from does
                        return interceptedMethod.handleResult(Mono.fromDirect(
                            Flux.from(publisher)
                                .doOnComplete(spanEnd::finish)
                                .doOnError(spanEnd::error)
                                .doOnCancel(spanEnd::finish)
                        ));
                    }
                    return interceptedMethod.handleResult(
                        Flux.from(publisher)
                            .doOnComplete(spanEnd::finish)
                            .doOnError(spanEnd::error)
                            .doOnCancel(spanEnd::finish)
                    );
                }
                case COMPLETION_STAGE -> {
                    CompletionStage<?> completionStage = interceptedMethod.interceptResultAsCompletionStage();
                    if (completionStage != null) {
                        completionStage = completionStage.whenComplete((o, throwable) -> {
                            if (throwable != null) {
                                logError(span, throwable);
                            }
                            span.finish();
                        });
                    }
                    return interceptedMethod.handleResult(completionStage);
                }
                case SYNCHRONOUS -> {
                    Object result = context.proceed();
                    span.finish();
                    return result;
                }
                default -> {
                    return interceptedMethod.unsupported();
                }
            }
        } catch (Exception e) {
            // thrown before the result could finish the span
            logError(span, e);
            span.finish();
            return interceptedMethod.handleException(e);
        }
    }

    private NewSpanMethod resolve(MethodInvocationContext<?, ?> context) {
        TracedMethod tracedMethod = TracedMethod.of(context);
        String className = context.getDeclaringType().getSimpleName();
        String operationName = null;
        if (tracedMethod.isNewSpan()) {
            operationName = tracedMethod.getNewSpanValue() != null
                ? tracedMethod.getNewSpanValue()
                : className + '.' + tracedMethod.getMethodName();
        }
        boolean synchronous = !context.isSuspend()
            && InterceptedMethod.of(context, conversionService).resultType() == InterceptedMethod.ResultType.SYNCHRONOUS;
        boolean single = Publishers.isSingle(context.getReturnType().getType());
        return new NewSpanMethod(tracedMethod, className, operationName, synchronous, single);
    }

    /**
     * The per-method data of the interceptor.
     *
     * @param tracedMethod  the span data of the method
     * @param className     the simple name of the declaring class
     * @param operationName the span name, {@code null} if the method is not a new span
     * @param synchronous   whether the method returns neither a reactive type nor a future
     * @param single        whether the reactive return type emits a single item
     */
    private record NewSpanMethod(TracedMethod tracedMethod,
                                 String className,
                                 @Nullable String operationName,
                                 boolean synchronous,
                                 boolean single) {
    }

    /**
     * Logs the error and finishes the span of a reactive result once, whatever the number of subscriptions: the
     * first terminal signal (error, completion or cancellation) of any subscription claims the span, and the
     * signals of the other subscriptions, overlapping or later, leave it alone.
     */
    private static final class SpanEnd {

        private final Span span;
        private final AtomicBoolean finished = new AtomicBoolean();

        SpanEnd(Span span) {
            this.span = span;
        }

        void error(Throwable throwable) {
            if (finished.compareAndSet(false, true)) {
                try {
                    logError(span, throwable);
                } finally {
                    span.finish();
                }
            }
        }

        void finish() {
            if (finished.compareAndSet(false, true)) {
                span.finish();
            }
        }
    }
}
