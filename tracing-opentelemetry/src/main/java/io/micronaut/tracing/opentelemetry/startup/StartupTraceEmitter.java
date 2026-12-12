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
package io.micronaut.tracing.opentelemetry.startup;

import io.micronaut.context.BeanContext;
import io.micronaut.context.BeanProvider;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.event.ApplicationEventListener;
import io.micronaut.context.event.StartupEvent;
import io.micronaut.core.annotation.Internal;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanBuilder;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import jakarta.inject.Singleton;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Emits the creations recorded by {@link StartupTraceRecorder} as a {@code micronaut.startup} trace on the
 * {@link StartupEvent}: a root span from the start of the context to the event, with a span per created bean,
 * nested under the bean that it was created for.
 *
 * @author Graeme Rocher
 * @since 8.4.0
 */
@Internal
@Singleton
@Requires(condition = StartupTraceCondition.class)
final class StartupTraceEmitter implements ApplicationEventListener<StartupEvent> {

    /**
     * The instrumentation scope of the startup trace.
     */
    static final String INSTRUMENTATION_NAME = "io.micronaut.startup";

    /**
     * The name of the root span.
     */
    static final String ROOT_SPAN_NAME = "micronaut.startup";

    static final AttributeKey<String> BEAN_TYPE = AttributeKey.stringKey("micronaut.bean.type");
    static final AttributeKey<String> INJECTION_KIND = AttributeKey.stringKey("micronaut.bean.injection.kind");
    static final AttributeKey<String> INJECTION_DECLARING_TYPE = AttributeKey.stringKey("micronaut.bean.injection.declaring_type");
    static final AttributeKey<String> INJECTION_MEMBER = AttributeKey.stringKey("micronaut.bean.injection.member");
    static final AttributeKey<Long> BEAN_COUNT = AttributeKey.longKey("micronaut.startup.bean_count");
    static final AttributeKey<Long> DROPPED_BEAN_COUNT = AttributeKey.longKey("micronaut.startup.dropped_bean_count");

    private static final String EXCEPTION_EVENT_NAME = "exception";
    private static final AttributeKey<String> EXCEPTION_TYPE = AttributeKey.stringKey("exception.type");
    private static final AttributeKey<String> EXCEPTION_MESSAGE = AttributeKey.stringKey("exception.message");
    private static final AttributeKey<String> EXCEPTION_STACKTRACE = AttributeKey.stringKey("exception.stacktrace");

    private final BeanContext beanContext;
    private final BeanProvider<OpenTelemetry> openTelemetry;

    StartupTraceEmitter(BeanContext beanContext, BeanProvider<OpenTelemetry> openTelemetry) {
        this.beanContext = beanContext;
        this.openTelemetry = openTelemetry;
    }

    @Override
    public void onApplicationEvent(StartupEvent event) {
        StartupTraceRecorder recorder = StartupTraceRecorder.remove(beanContext);
        if (recorder == null) {
            return;
        }
        // stop recording first: the creation of the OpenTelemetry bean below is not part of the startup trace
        StartupTraceRecorder.Recording recording = recorder.finish();
        if (!openTelemetry.isPresent()) {
            return;
        }
        emit(openTelemetry.get().getTracer(INSTRUMENTATION_NAME), recorder, recording);
    }

    static void emit(Tracer tracer, StartupTraceRecorder recorder, StartupTraceRecorder.Recording recording) {
        SpanBuilder rootBuilder = tracer.spanBuilder(ROOT_SPAN_NAME)
            .setNoParent()
            .setStartTimestamp(recording.startEpochNanos(), TimeUnit.NANOSECONDS)
            .setAttribute(BEAN_COUNT, (long) recording.creations().size());
        if (recording.dropped() > 0) {
            rootBuilder.setAttribute(DROPPED_BEAN_COUNT, (long) recording.dropped());
        }
        Span root = rootBuilder.startSpan();
        Context rootContext = Context.root().with(root);
        Map<StartupTraceRecorder.Creation, Context> contexts = new IdentityHashMap<>();
        // in creation order: the bean that a bean is created for is started first
        for (StartupTraceRecorder.RecordedCreation recorded : recording.creations()) {
            StartupTraceRecorder.Creation creation = recorded.creation();
            Context parent = creation.parent == null ? rootContext : contexts.getOrDefault(creation.parent, rootContext);
            SpanBuilder builder = tracer.spanBuilder("create " + creation.beanType.getSimpleName())
                .setParent(parent)
                .setStartTimestamp(recorder.epochNanos(creation.startNanoTime), TimeUnit.NANOSECONDS)
                .setAttribute(BEAN_TYPE, creation.beanType.getName());
            StartupTraceRecorder.InjectionPoint injection = creation.injection;
            if (injection != null) {
                builder.setAttribute(INJECTION_KIND, injection.kind())
                    .setAttribute(INJECTION_DECLARING_TYPE, injection.declaringType())
                    .setAttribute(INJECTION_MEMBER, injection.member());
            }
            Span span = builder.startSpan();
            contexts.put(creation, parent.with(span));
            // a creation still in progress at the event ends with the recording
            long end = recorded.ended() ? recorder.epochNanos(recorded.endNanoTime()) : recording.endEpochNanos();
            StartupTraceRecorder.Failure failure = recorded.failure();
            if (failure != null) {
                // at the time of the failure, which ended the creation, not at the time of the replay
                span.addEvent(EXCEPTION_EVENT_NAME, exceptionAttributes(failure), end, TimeUnit.NANOSECONDS);
                span.setStatus(StatusCode.ERROR);
            }
            span.end(end, TimeUnit.NANOSECONDS);
        }
        root.end(recording.endEpochNanos(), TimeUnit.NANOSECONDS);
    }

    private static Attributes exceptionAttributes(StartupTraceRecorder.Failure failure) {
        return Attributes.builder()
            .put(EXCEPTION_TYPE, failure.type())
            .put(EXCEPTION_MESSAGE, failure.message())
            .put(EXCEPTION_STACKTRACE, failure.stackTrace())
            .build();
    }
}
