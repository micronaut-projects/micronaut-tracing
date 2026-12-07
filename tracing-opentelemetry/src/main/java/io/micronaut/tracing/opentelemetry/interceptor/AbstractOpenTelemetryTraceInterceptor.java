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

import io.micronaut.aop.InterceptPhase;
import io.micronaut.aop.MethodInterceptor;
import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.type.Argument;
import io.micronaut.tracing.annotation.SpanTag;
import io.micronaut.tracing.util.TracedMethod;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.instrumentation.api.incubator.semconv.util.ClassAndMethod;
import io.opentelemetry.instrumentation.api.instrumenter.Instrumenter;
import jakarta.inject.Named;
import org.jspecify.annotations.Nullable;

/**
 * Implements tracing logic for {@code ContinueSpan} and {@code NewSpan}
 * using the Open Telemetry API.
 *
 * @author Nemanja Mikic
 * @since 4.2.0
 */
public abstract sealed class AbstractOpenTelemetryTraceInterceptor implements MethodInterceptor<Object, Object>
    permits ContinueSpanOpenTelemetryTraceInterceptor, NewSpanOpenTelemetryTraceInterceptor {

    protected final Instrumenter<ClassAndMethod, Object> instrumenter;

    /**
     * Initialize the interceptor with tracer and conversion service.
     *
     * @param instrumenter the ClassAndMethod Instrumenter
     */
    protected AbstractOpenTelemetryTraceInterceptor(@Named("micronautCodeTelemetryInstrumenter") Instrumenter<ClassAndMethod, Object> instrumenter) {
        this.instrumenter = instrumenter;
    }

    @Override
    public int getOrder() {
        return InterceptPhase.TRACE.getPosition();
    }

    /**
     * Adds the {@link SpanTag} parameters of the method as attributes of the span.
     *
     * @param span            the span
     * @param tracedMethod    the span data of the method
     * @param parameterValues the parameter values
     */
    static void tagArguments(Span span, TracedMethod tracedMethod, @Nullable Object[] parameterValues) {
        int[] tagIndexes = tracedMethod.getTagIndexes();
        if (tagIndexes.length == 0) {
            return;
        }
        String[] tagNames = tracedMethod.getTagNames();
        boolean typed = tracedMethod.isTypedTags();
        for (int i = 0; i < tagIndexes.length; i++) {
            Object value = parameterValues[tagIndexes[i]];
            if (value == null) {
                continue;
            }
            if (typed) {
                setTypedAttribute(span, tagNames[i], value);
            } else {
                span.setAttribute(tagNames[i], value.toString());
            }
        }
    }

    /**
     * Sets an attribute with the OpenTelemetry type of the value, as the OpenTelemetry instrumentation does
     * for {@code @SpanAttribute} parameters: integral numbers as {@code long}, floating-point numbers as
     * {@code double}, booleans as {@code boolean} and other values as strings.
     *
     * @param span  the span
     * @param name  the attribute name
     * @param value the value
     */
    private static void setTypedAttribute(Span span, String name, Object value) {
        switch (value) {
            case Long l -> span.setAttribute(name, l);
            case Integer n -> span.setAttribute(name, n.longValue());
            case Short n -> span.setAttribute(name, n.longValue());
            case Byte n -> span.setAttribute(name, n.longValue());
            case Double d -> span.setAttribute(name, d);
            case Float f -> span.setAttribute(name, f.doubleValue());
            case Boolean b -> span.setAttribute(name, b);
            default -> span.setAttribute(name, value.toString());
        }
    }

    /**
     * Adds the {@link SpanTag} parameters of the method as attributes of the current span.
     *
     * @param context the invocation context
     */
    public static void tagArguments(MethodInvocationContext<?, ?> context) {
        Argument<?>[] arguments = context.getArguments();
        Object[] parameterValues = context.getParameterValues();
        for (int i = 0; i < arguments.length; i++) {
            Argument<?> argument = arguments[i];
            AnnotationMetadata annotationMetadata = argument.getAnnotationMetadata();
            if (annotationMetadata.hasAnnotation(SpanTag.class)) {
                Object v = parameterValues[i];
                if (v != null) {
                    String tagName = annotationMetadata.stringValue(SpanTag.class).orElse(argument.getName());
                    Span span = Span.current();
                    span.setAttribute(tagName, v.toString());
                }
            }
        }
    }
}
