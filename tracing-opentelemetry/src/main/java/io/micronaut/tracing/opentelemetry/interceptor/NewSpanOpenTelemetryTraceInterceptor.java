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
package io.micronaut.tracing.opentelemetry.interceptor;

import io.micronaut.aop.InterceptedMethod;
import io.micronaut.aop.InterceptorBean;
import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.tracing.annotation.NewSpan;
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext;
import io.micronaut.tracing.util.TracedMethod;
import io.micronaut.tracing.util.PropagatedContextPublisher;
import io.micronaut.tracing.util.TracedMethodCache;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.instrumentation.api.incubator.semconv.util.ClassAndMethod;
import io.opentelemetry.instrumentation.api.instrumenter.Instrumenter;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Implements tracing logic for {@code ContinueSpan} and {@code NewSpan}
 * using the Open Telemetry API.
 *
 * @author Nemanja Mikic
 * @since 4.2.0
 */
@Internal
@Singleton
@Requires(beans = Tracer.class)
@InterceptorBean(NewSpan.class)
public final class NewSpanOpenTelemetryTraceInterceptor extends AbstractOpenTelemetryTraceInterceptor {

    private final ConversionService conversionService;
    private final TracedMethodCache<NewSpanMethod> methods = new TracedMethodCache<>(this::resolve);

    /**
     * Initialize the interceptor with tracer and conversion service.
     *
     * @param instrumenter      The ClassAndMethod Instrumenter
     * @param conversionService The conversion service
     */
    public NewSpanOpenTelemetryTraceInterceptor(@Named("micronautCodeTelemetryInstrumenter") Instrumenter<ClassAndMethod, Object> instrumenter,
                                                ConversionService conversionService) {
        super(instrumenter);
        this.conversionService = conversionService;
    }

    // errors such as AssertionError must end the span too; the error is rethrown unchanged
    @SuppressWarnings("java:S1181")
    @Nullable
    @Override
    public Object intercept(MethodInvocationContext<Object, Object> context) {
        NewSpanMethod method = methods.get(context);
        ClassAndMethod classAndMethod = method.classAndMethod;
        if (classAndMethod == null) {
            return context.proceed();
        }
        Context currentContext = Context.current();
        // don't create a nested span if you're not supposed to.
        if (!instrumenter.shouldStart(currentContext, classAndMethod)) {
            return context.proceed();
        }
        if (method.synchronous) {
            return interceptSynchronous(context, method, currentContext);
        }

        InterceptedMethod interceptedMethod = InterceptedMethod.of(context, conversionService);
        final Context newContext = instrumenter.start(currentContext, classAndMethod);
        SpanEnd spanEnd = new SpanEnd(instrumenter, newContext, classAndMethod);
        PropagatedContext spanPropagatedContext = PropagatedContext.getOrEmpty()
            .plus(new OpenTelemetryPropagationContext(newContext));
        try {
            if (PropagatedContext.supportsScopes()) {
                // thread-local mode: a scope avoids allocating a capturing callback on every call
                try (var _ = spanPropagatedContext.propagate()) {
                    return proceedInSpan(context, method, interceptedMethod, newContext, spanEnd, spanPropagatedContext);
                }
            }
            // the scoped-value propagation mode doesn't support scopes, so it needs a callback
            return spanPropagatedContext.propagate(() -> proceedInSpan(context, method, interceptedMethod,
                newContext, spanEnd, spanPropagatedContext));
        } catch (Exception e) {
            spanEnd.accept(e);
            return interceptedMethod.handleException(e);
        } catch (Error e) {
            // an error such as AssertionError thrown before a publisher or a stage is returned: no completion
            // callback can end the span, so it ends here and the error is rethrown unchanged
            spanEnd.accept(e);
            throw e;
        }
    }

    @Nullable
    private static Object proceedInSpan(MethodInvocationContext<Object, Object> context,
                                        NewSpanMethod method,
                                        InterceptedMethod interceptedMethod,
                                        Context newContext,
                                        SpanEnd spanEnd,
                                        PropagatedContext spanPropagatedContext) {
        tagArguments(Span.fromContext(newContext), method.tracedMethod, context.getParameterValues());

        switch (interceptedMethod.resultType()) {
            case PUBLISHER -> {
                Publisher<?> publisher = PropagatedContextPublisher.of(interceptedMethod.interceptResultAsPublisher(),
                    spanPropagatedContext, NewSpanOpenTelemetryTraceInterceptor::withCurrentOpenTelemetryContext);
                // end the span exactly once, on the terminal signal: completion, error or cancellation. A
                // single result is observed without cancelling the upstream after its item, so a caller of an
                // @SingleResult Publisher still sees an error that follows the item; the span ends with the
                // item on completion. Mono.fromDirect passes every signal through, so a Mono is not cancelled
                // after its value either
                Flux<?> flux = method.single
                    ? Flux.defer(() -> {
                        // the item of this subscription: only the guard that ends the span is shared
                        AtomicReference<Object> item = new AtomicReference<>();
                        return Flux.from(publisher)
                            .doOnNext(value -> item.compareAndSet(null, value))
                            .doOnComplete(() -> spanEnd.success(item.get()))
                            .doOnCancel(() -> spanEnd.success(item.get()));
                    })
                    : Flux.from(publisher).doOnComplete(spanEnd).doOnCancel(spanEnd);
                flux = flux.doOnError(spanEnd);
                return interceptedMethod.handleResult(method.single ? Mono.fromDirect(flux) : flux);
            }
            case COMPLETION_STAGE -> {
                return interceptedMethod.handleResult(
                    interceptedMethod.interceptResultAsCompletionStage().whenComplete(spanEnd::end));
            }
            case SYNCHRONOUS -> {
                Object response = context.proceed();
                spanEnd.success(response);
                return response;
            }
            default -> {
                return interceptedMethod.unsupported();
            }
        }
    }

    private @Nullable Object interceptSynchronous(MethodInvocationContext<Object, Object> context,
                                                  NewSpanMethod method,
                                                  Context currentContext) {
        ClassAndMethod classAndMethod = method.classAndMethod;
        Context newContext = instrumenter.start(currentContext, classAndMethod);
        PropagatedContext spanPropagatedContext = PropagatedContext.getOrEmpty()
            .plus(new OpenTelemetryPropagationContext(newContext));
        // the span ends while its context is current, so that the end listeners see it
        if (PropagatedContext.supportsScopes()) {
            // thread-local mode: a scope avoids allocating a capturing callback on every call
            try (var _ = spanPropagatedContext.propagate()) {
                return proceedAndEnd(context, method, classAndMethod, newContext);
            }
        }
        // the scoped-value propagation mode doesn't support scopes, so it needs a callback
        return spanPropagatedContext.propagate(() -> proceedAndEnd(context, method, classAndMethod, newContext));
    }

    // errors such as AssertionError must end the span too; the throwable is rethrown unchanged
    @SuppressWarnings("java:S1181")
    private @Nullable Object proceedAndEnd(MethodInvocationContext<Object, Object> context,
                                           NewSpanMethod method,
                                           ClassAndMethod classAndMethod,
                                           Context newContext) {
        Object response;
        try {
            tagArguments(Span.fromContext(newContext), method.tracedMethod, context.getParameterValues());
            response = context.proceed();
        } catch (Throwable e) {
            instrumenter.end(newContext, classAndMethod, null, e);
            throw e;
        }
        instrumenter.end(newContext, classAndMethod, response, null);
        return response;
    }

    private NewSpanMethod resolve(MethodInvocationContext<?, ?> context) {
        TracedMethod tracedMethod = TracedMethod.of(context);
        if (!tracedMethod.isNewSpan()) {
            return new NewSpanMethod(tracedMethod, null, false, false);
        }
        String operationName = tracedMethod.getNewSpanValue();
        String methodName = operationName == null
            ? tracedMethod.getMethodName()
            : tracedMethod.getMethodName() + '#' + operationName;
        ClassAndMethod classAndMethod = ClassAndMethod.create(context.getDeclaringType(), methodName);
        boolean synchronous = !context.isSuspend()
            && InterceptedMethod.of(context, conversionService).resultType() == InterceptedMethod.ResultType.SYNCHRONOUS;
        // also an @SingleResult publisher, the default value of the annotation included
        boolean single = context.getReturnType().isSingleResult();
        return new NewSpanMethod(tracedMethod, classAndMethod, synchronous, single);
    }

    /**
     * Completes the propagated context of the caller of a reactive method with its current OpenTelemetry
     * context, when it has no OpenTelemetry element (e.g. a call outside of an HTTP request) or one that is not
     * current (e.g. a child span the caller made current with {@code makeCurrent()}), so that the downstream
     * callbacks run in the context of the caller, not in the span of the method.
     *
     * @param callerContext the propagated context of the caller
     * @return the propagated context of the caller, with its OpenTelemetry context
     */
    private static PropagatedContext withCurrentOpenTelemetryContext(PropagatedContext callerContext) {
        Context current = Context.current();
        OpenTelemetryPropagationContext element = callerContext.findOrNull(OpenTelemetryPropagationContext.class);
        if (element == null) {
            return callerContext.plus(new OpenTelemetryPropagationContext(current));
        }
        if (element.context() == current) {
            return callerContext;
        }
        // the caller made a context current without propagating it, e.g. a child span with makeCurrent()
        return callerContext.replace(element, new OpenTelemetryPropagationContext(current));
    }

    /**
     * The per-method data of the interceptor.
     *
     * @param tracedMethod   the span data of the method
     * @param classAndMethod the request of the instrumenter, {@code null} if the method is not a new span
     * @param synchronous    whether the method returns neither a reactive type nor a future
     * @param single         whether the reactive return type emits a single item
     */
    private record NewSpanMethod(TracedMethod tracedMethod,
                                 @Nullable ClassAndMethod classAndMethod,
                                 boolean synchronous,
                                 boolean single) {
    }

    /**
     * Ends the span once, whichever of the completion, error or cancellation signals comes first.
     */
    private static final class SpanEnd extends AtomicBoolean implements Runnable, Consumer<Throwable> {

        private final transient Instrumenter<ClassAndMethod, Object> instrumenter;
        private final transient Context context;
        private final transient ClassAndMethod classAndMethod;

        SpanEnd(Instrumenter<ClassAndMethod, Object> instrumenter, Context context, ClassAndMethod classAndMethod) {
            this.instrumenter = instrumenter;
            this.context = context;
            this.classAndMethod = classAndMethod;
        }

        void end(@Nullable Object response, @Nullable Throwable error) {
            if (compareAndSet(false, true)) {
                instrumenter.end(context, classAndMethod, response, error);
            }
        }

        void success(@Nullable Object response) {
            end(response, null);
        }

        /**
         * Completion or cancellation.
         */
        @Override
        public void run() {
            end(null, null);
        }

        @Override
        public void accept(Throwable throwable) {
            end(null, throwable);
        }
    }
}
