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
package io.micronaut.tracing.opentelemetry.instrument.util;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.NonNull;
import io.micronaut.core.annotation.Nullable;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.api.metrics.MeterProvider;
import io.opentelemetry.instrumentation.api.instrumenter.InstrumenterBuilder;
import io.opentelemetry.instrumentation.api.instrumenter.OperationListener;
import io.opentelemetry.instrumentation.api.instrumenter.OperationMetrics;

import java.util.List;
import java.util.Objects;

/**
 * An {@link OperationMetrics} registered by default by the Micronaut instrumenter factories that is only
 * applied to the instrumenter when it is {@link #isEnabled() enabled}.
 *
 * <p>Metric listeners run for every operation (they copy the {@code Context} and merge the start and end
 * attributes) even when the metrics are dropped, so the factories only apply the default metrics when they
 * are exported. {@link OperationMetrics} beans contributed by the application are not wrapped and are always
 * applied.</p>
 *
 * @author Graeme Rocher
 * @since 8.4.0
 */
@Internal
public final class DefaultOperationMetrics implements OperationMetrics {

    /**
     * The name of the histogram used to probe whether a meter records metrics. It is never recorded to,
     * so the SDK exports no point for it.
     */
    private static final String PROBE_INSTRUMENT = "micronaut.tracing.metrics.probe";

    private final OperationMetrics delegate;
    private final boolean enabled;

    /**
     * @param delegate the metrics to apply when enabled
     * @param enabled  whether the metrics are applied
     */
    public DefaultOperationMetrics(@NonNull OperationMetrics delegate, boolean enabled) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.enabled = enabled;
    }

    /**
     * @return whether the metrics are applied to the instrumenter
     */
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public OperationListener create(Meter meter) {
        return delegate.create(meter);
    }

    /**
     * Adds the given metrics to the builder, skipping disabled {@link DefaultOperationMetrics}.
     *
     * @param builder          the instrumenter builder
     * @param operationMetrics the metrics
     */
    public static void addTo(@NonNull InstrumenterBuilder<?, ?> builder, @NonNull List<OperationMetrics> operationMetrics) {
        for (OperationMetrics metrics : operationMetrics) {
            if (!(metrics instanceof DefaultOperationMetrics defaultMetrics) || defaultMetrics.enabled) {
                builder.addOperationMetrics(metrics);
            }
        }
    }

    /**
     * Resolves whether default metrics should be recorded.
     *
     * <p>An explicitly configured value wins. Otherwise the metrics are enabled only when the
     * {@link MeterProvider} of the given {@link OpenTelemetry} records metrics. This covers every way of
     * configuring metrics: an {@code otel.metrics.exporter} other than {@code none} (Micronaut's default),
     * a {@code MetricReader} registered through an {@code OpenTelemetryBuilderCustomizer}, or an
     * {@link OpenTelemetry} instance provided by the application or the Java agent. The OpenTelemetry SDK
     * hands out no-op meters when its meter provider has no metric reader.</p>
     *
     * @param configured          the configured value, {@code null} if not configured
     * @param openTelemetry       the OpenTelemetry instance
     * @param instrumentationName the instrumentation scope name used to probe the meter provider
     * @return whether the default metrics should be recorded
     */
    public static boolean isEnabled(@Nullable Boolean configured, @NonNull OpenTelemetry openTelemetry, @NonNull String instrumentationName) {
        if (configured != null) {
            return configured;
        }
        return recordsMetrics(openTelemetry, instrumentationName);
    }

    /**
     * Checks whether the meter provider of the given {@link OpenTelemetry} records metrics.
     *
     * @param openTelemetry       the OpenTelemetry instance
     * @param instrumentationName the instrumentation scope name used to probe the meter provider
     * <p>A meter whose class is not the no-op meter class can still drop everything, for example the
     * {@code ApplicationMeter} of the OpenTelemetry Java agent that wraps the agent's no-op meter when
     * {@code otel.metrics.exporter=none}, so this also asks a probe instrument whether it is
     * {@link io.opentelemetry.api.metrics.DoubleHistogram#isEnabled() enabled}.</p>
     *
     * @return {@code false} if the meter provider only hands out no-op meters
     */
    public static boolean recordsMetrics(@NonNull OpenTelemetry openTelemetry, @NonNull String instrumentationName) {
        Meter meter = recordingMeter(openTelemetry, instrumentationName);
        return meter != null && meter.histogramBuilder(PROBE_INSTRUMENT).build().isEnabled();
    }

    /**
     * Checks whether the meter provider of the given {@link OpenTelemetry} records the given histogram: the
     * instrument that the default metrics record to, so that an SDK view dropping other instruments (for
     * example {@code micronaut.*}) or only this one decides for it.
     *
     * <p>The default metrics register their instruments first, so that the SDK keeps their advice (such as the
     * bucket boundaries of a histogram), which only the first registration of an instrument sets. The probe
     * histogram is then built with the name, unit and description of the instrument of the default metrics, so
     * the SDK resolves it to that same instrument instead of registering a conflicting one. It is never
     * recorded to.</p>
     *
     * @param openTelemetry       the OpenTelemetry instance
     * @param instrumentationName the instrumentation scope name of the default metrics
     * @param metrics             the default metrics, which register the histogram
     * @param histogramName       the name of the histogram of the default metrics
     * @param unit                the unit of that histogram
     * @param description         the description of that histogram
     * @return whether the meter provider records the histogram
     */
    public static boolean recordsHistogram(@NonNull OpenTelemetry openTelemetry,
                                           @NonNull String instrumentationName,
                                           @NonNull OperationMetrics metrics,
                                           @NonNull String histogramName,
                                           @NonNull String unit,
                                           @NonNull String description) {
        Meter meter = recordingMeter(openTelemetry, instrumentationName);
        if (meter == null) {
            return false;
        }
        // registers the instruments with their advice; the listener itself is not used
        metrics.create(meter);
        return meter.histogramBuilder(histogramName)
            .setUnit(unit)
            .setDescription(description)
            .build()
            .isEnabled();
    }

    @Nullable
    private static Meter recordingMeter(OpenTelemetry openTelemetry, String instrumentationName) {
        MeterProvider meterProvider = openTelemetry.getMeterProvider();
        MeterProvider noop = MeterProvider.noop();
        if (meterProvider == null || meterProvider == noop) {
            return null;
        }
        Meter meter = meterProvider.get(instrumentationName);
        return meter.getClass() == noop.get(instrumentationName).getClass() ? null : meter;
    }
}
