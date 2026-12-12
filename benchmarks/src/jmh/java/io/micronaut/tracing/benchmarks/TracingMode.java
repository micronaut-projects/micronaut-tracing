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
package io.micronaut.tracing.benchmarks;

import java.util.HashMap;
import java.util.Map;

import io.micronaut.context.BeanContext;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.trace.samplers.Sampler;

/**
 * The tracing configurations compared by the benchmarks. The {@code @Param} values of the benchmarks are
 * the {@link #name()}s of these constants.
 */
public enum TracingMode {

    /**
     * A: tracing disabled ({@code micronaut.otel.enabled=false}), so no OpenTelemetry bean, filter or
     * interceptor is created. This is the baseline.
     */
    NONE,

    /**
     * B: OpenTelemetry with the Micronaut defaults: every exporter {@code none}, default sampler
     * ({@code parentbased_always_on}), so every span is recorded and then dropped.
     */
    OTEL,

    /**
     * C: B plus a {@code BatchSpanProcessor} with a no-op exporter, i.e. 100% sampling and a realistic
     * span pipeline without any I/O.
     */
    OTEL_NOOP_EXPORTER,

    /**
     * D: B with a {@code parentbased_traceidratio} sampler at 10%.
     */
    OTEL_RATIO_10;

    /**
     * @return the application properties for this mode
     */
    public Map<String, Object> properties() {
        Map<String, Object> props = new HashMap<>();
        props.put("micronaut.server.port", -1);
        props.put("micronaut.application.name", "tracing-benchmarks");
        if (this == NONE) {
            props.put("micronaut.otel.enabled", false);
            return props;
        }
        // pinned so that OTEL_* environment variables or system properties cannot change what a mode measures
        props.put("otel.traces.sampler", "parentbased_always_on");
        props.put("otel.traces.exporter", "none");
        props.put("otel.metrics.exporter", "none");
        props.put("otel.logs.exporter", "none");
        switch (this) {
            case OTEL -> { }
            case OTEL_NOOP_EXPORTER -> props.put(NoopSpanProcessorFactory.PROPERTY, true);
            case OTEL_RATIO_10 -> {
                props.put("otel.traces.sampler", "parentbased_traceidratio");
                props.put("otel.traces.sampler.arg", "0.1");
            }
            default -> throw new IllegalStateException("Unknown mode " + this);
        }
        return props;
    }

    /**
     * Fails unless the context traces with the sampler of this mode, so that a benchmark cannot silently
     * measure another configuration.
     *
     * @param context the started benchmark context
     */
    public void verifySampler(BeanContext context) {
        if (this == NONE) {
            return;
        }
        if (!(context.getBean(OpenTelemetry.class) instanceof OpenTelemetrySdk sdk)) {
            throw new IllegalStateException("No OpenTelemetry SDK for " + this);
        }
        String sampler = sdk.getSdkTracerProvider().getSampler().getDescription();
        Sampler expectedRoot = this == OTEL_RATIO_10 ? Sampler.traceIdRatioBased(0.1) : Sampler.alwaysOn();
        String expected = Sampler.parentBased(expectedRoot).getDescription();
        if (!sampler.equals(expected)) {
            throw new IllegalStateException("Unexpected sampler " + sampler + " for " + this + ", expected " + expected);
        }
    }
}
