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
package io.micronaut.tracing.micrometer.opentelemetry;

import io.micrometer.tracing.CurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelBaggageManager;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelPropagator;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.micrometer.tracing.propagation.Propagator;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Primary;
import io.micronaut.context.annotation.Requires;
import io.micronaut.tracing.micrometer.MicrometerTracingConfigurationProperties;
import io.opentelemetry.api.OpenTelemetry;
import jakarta.inject.Singleton;

/**
 * Creates Micrometer Tracing bridge beans backed by OpenTelemetry. The bridge beans that
 * work with OpenTelemetry trace contexts (tracer, baggage manager and propagator) are only
 * created when the Micrometer {@link CurrentTraceContext} is the {@link OtelCurrentTraceContext}
 * created here; when another {@link CurrentTraceContext} bean is supplied the bridge backs off.
 * No bridge bean is created without the backing {@link OpenTelemetry} and OpenTelemetry tracer
 * beans, for example when {@code micronaut.otel.enabled} is {@code false}.
 *
 * @author Nemanja Mikic
 * @since 8.4.0
 */
@Factory
@Requires(beans = {MicrometerTracingConfigurationProperties.class, OpenTelemetry.class, io.opentelemetry.api.trace.Tracer.class})
public class MicrometerOpenTelemetryTracingFactory {

    /**
     * Creates a Micrometer current trace context.
     *
     * @return Micrometer current trace context
     */
    @Singleton
    @Requires(missingBeans = CurrentTraceContext.class)
    OtelCurrentTraceContext currentTraceContext() {
        return new OtelCurrentTraceContext();
    }

    /**
     * Creates a Micrometer baggage manager. The OpenTelemetry bridge baggage manager reads
     * baggage through an {@link OtelCurrentTraceContext}, so like the tracer it is only
     * created when the current trace context bean is the OpenTelemetry implementation.
     *
     * @param configuration Micrometer tracing configuration
     * @param currentTraceContext OpenTelemetry Micrometer current trace context
     * @return Micrometer baggage manager
     */
    @Singleton
    @Primary
    @Requires(beans = OtelCurrentTraceContext.class)
    @Requires(missingBeans = OtelBaggageManager.class)
    OtelBaggageManager baggageManager(MicrometerTracingConfigurationProperties configuration,
                                      OtelCurrentTraceContext currentTraceContext) {
        MicrometerTracingConfigurationProperties.Baggage baggage = configuration.getBaggage();
        // OtelBaggageManager(currentTraceContext, remoteFields, tagFields)
        return new OtelBaggageManager(currentTraceContext, baggage.getRemoteFields(), baggage.getCorrelationFields());
    }

    /**
     * Creates a Micrometer tracer backed by OpenTelemetry. The OpenTelemetry bridge tracer
     * requires an {@link OtelCurrentTraceContext}, so the tracer is only created when the
     * current trace context bean is the OpenTelemetry implementation.
     *
     * @param tracer OpenTelemetry tracer
     * @param currentTraceContext Micrometer current trace context
     * @param baggageManager Micrometer baggage manager
     * @return Micrometer tracer
     */
    @Singleton
    @Requires(beans = {io.opentelemetry.api.trace.Tracer.class, OtelCurrentTraceContext.class})
    @Requires(missingBeans = io.micrometer.tracing.Tracer.class)
    io.micrometer.tracing.Tracer micrometerTracer(io.opentelemetry.api.trace.Tracer tracer,
                                                  OtelCurrentTraceContext currentTraceContext,
                                                  OtelBaggageManager baggageManager) {
        return new OtelTracer(tracer, currentTraceContext, event -> {
            // Micronaut does not publish Micrometer span events for this bridge.
        }, baggageManager);
    }

    /**
     * Creates a Micrometer propagator backed by OpenTelemetry propagators. The propagator
     * extracts OpenTelemetry trace contexts, so like the tracer it is only created when the
     * current trace context bean is the OpenTelemetry implementation.
     *
     * @param openTelemetry OpenTelemetry instance
     * @param tracer OpenTelemetry tracer
     * @return Micrometer propagator
     */
    @Singleton
    @Requires(beans = {OpenTelemetry.class, io.opentelemetry.api.trace.Tracer.class, OtelCurrentTraceContext.class})
    @Requires(missingBeans = Propagator.class)
    Propagator propagator(OpenTelemetry openTelemetry, io.opentelemetry.api.trace.Tracer tracer) {
        return new OtelPropagator(openTelemetry.getPropagators(), tracer);
    }
}
