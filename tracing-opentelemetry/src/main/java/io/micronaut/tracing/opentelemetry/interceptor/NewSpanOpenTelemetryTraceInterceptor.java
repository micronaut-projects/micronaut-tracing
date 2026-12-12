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
import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.core.util.StringUtils;
import io.micronaut.tracing.annotation.NewSpan;
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext;
import io.micronaut.tracing.util.MethodNameFormatter;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.instrumentation.api.incubator.semconv.util.ClassAndMethod;
import io.opentelemetry.instrumentation.api.instrumenter.Instrumenter;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import reactor.core.publisher.Flux;

import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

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

    @Nullable
    @Override
    public Object intercept(MethodInvocationContext<Object, Object> context) {
        AnnotationValue<NewSpan> newSpan = context.getAnnotation(NewSpan.class);
        if (newSpan == null) {
            return context.proceed();
        }
        ClassAndMethod classAndMethod = classAndMethod(context, newSpan);
        InterceptedMethod interceptedMethod = InterceptedMethod.of(context, conversionService);

        Context currentContext = Context.current();
        if (!instrumenter.shouldStart(currentContext, classAndMethod)) {
            return context.proceed();
        }

        final Context newContext = instrumenter.start(currentContext, classAndMethod);

        try (PropagatedContext.Scope ignore = PropagatedContext.getOrEmpty()
            .plus(new OpenTelemetryPropagationContext(newContext))
            .propagate()) {

            tagArguments(context);

            return switch (interceptedMethod.resultType()) {
                case PUBLISHER -> interceptPublisher(context, interceptedMethod, newContext, classAndMethod);
                case COMPLETION_STAGE -> interceptCompletionStage(interceptedMethod, newContext, classAndMethod);
                case SYNCHRONOUS -> {
                    Object response = context.proceed();
                    instrumenter.end(newContext, classAndMethod, response, null);
                    yield response;
                }
                default -> interceptedMethod.unsupported();
            };
        } catch (Exception e) {
            instrumenter.end(newContext, classAndMethod, null, e);
            return interceptedMethod.handleException(e);
        }
    }

    /**
     * @return the operation of the span: the method, followed by the operation name of the annotation, if any
     */
    private static ClassAndMethod classAndMethod(MethodInvocationContext<Object, Object> context, AnnotationValue<NewSpan> newSpan) {
        String methodName = MethodNameFormatter.format(context.getDeclaringType(), context.getMethodName());
        String operationName = newSpan.stringValue().orElse("");
        if (StringUtils.isNotEmpty(operationName)) {
            methodName = methodName + '#' + operationName;
        }
        return ClassAndMethod.create(context.getDeclaringType(), methodName);
    }

    /**
     * Ends the operation once: on the item of a single-result publisher, with the item as the response, otherwise
     * on completion, error or cancellation without a response, so that no item of a multi-item stream is retained.
     */
    private Object interceptPublisher(MethodInvocationContext<Object, Object> context,
                                      InterceptedMethod interceptedMethod,
                                      Context newContext,
                                      ClassAndMethod classAndMethod) {
        AtomicBoolean ended = new AtomicBoolean();
        Flux<?> publisher = Flux.from(interceptedMethod.interceptResultAsPublisher());
        // also an @SingleResult publisher, the default value of the annotation included
        if (context.getReturnType().isSingleResult()) {
            publisher = publisher.doOnNext(value -> endOnce(ended, newContext, classAndMethod, value, null));
        }
        return interceptedMethod.handleResult(
            publisher
                .doOnComplete(() -> endOnce(ended, newContext, classAndMethod, null, null))
                .doOnCancel(() -> endOnce(ended, newContext, classAndMethod, null, null))
                .doOnError(throwable -> endOnce(ended, newContext, classAndMethod, null, throwable))
        );
    }

    private Object interceptCompletionStage(InterceptedMethod interceptedMethod,
                                            Context newContext,
                                            ClassAndMethod classAndMethod) {
        CompletionStage<?> completionStage = interceptedMethod.interceptResultAsCompletionStage();
        if (completionStage != null) {
            completionStage = completionStage.whenComplete((o, throwable) ->
                instrumenter.end(newContext, classAndMethod, throwable == null ? o : null, throwable));
        }
        return interceptedMethod.handleResult(completionStage);
    }

    private void endOnce(AtomicBoolean ended,
                         Context newContext,
                         ClassAndMethod classAndMethod,
                         @Nullable Object response,
                         @Nullable Throwable error) {
        if (ended.compareAndSet(false, true)) {
            instrumenter.end(newContext, classAndMethod, response, error);
        }
    }
}
