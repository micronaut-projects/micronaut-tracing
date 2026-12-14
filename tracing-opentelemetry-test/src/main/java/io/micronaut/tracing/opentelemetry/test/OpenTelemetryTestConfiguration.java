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
package io.micronaut.tracing.opentelemetry.test;

import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.core.util.Toggleable;
import org.jspecify.annotations.Nullable;

/**
 * The settings of the OpenTelemetry test support. The beans of this module are conditional on these
 * properties; this type describes them for the configuration reference and IDE completion.
 *
 * @since 8.4.0
 */
@ConfigurationProperties(OpenTelemetryTestFactory.PREFIX)
public class OpenTelemetryTestConfiguration implements Toggleable {

    /**
     * The default enabled value.
     */
    public static final boolean DEFAULT_ENABLED = true;

    /**
     * The default reset-before-each value.
     */
    public static final boolean DEFAULT_RESET_BEFORE_EACH = true;

    private boolean enabled = DEFAULT_ENABLED;
    private boolean resetBeforeEach = DEFAULT_RESET_BEFORE_EACH;
    private Metrics metrics = new Metrics();

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Enables the in-memory span exporter, the in-memory metric reader and {@link TestSpans}. Default {@value #DEFAULT_ENABLED}.
     *
     * @param enabled whether the test support is enabled
     */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * @return whether the captured spans are reset before each {@code @MicronautTest} test method
     */
    public boolean isResetBeforeEach() {
        return resetBeforeEach;
    }

    /**
     * Resets the captured spans before each {@code @MicronautTest} test method. Default {@value #DEFAULT_RESET_BEFORE_EACH}.
     *
     * @param resetBeforeEach whether to reset the captured spans before each test method
     */
    public void setResetBeforeEach(boolean resetBeforeEach) {
        this.resetBeforeEach = resetBeforeEach;
    }

    /**
     * @return the metrics settings
     */
    public Metrics getMetrics() {
        return metrics;
    }

    /**
     * Sets the metrics settings.
     *
     * @param metrics the metrics settings
     */
    public void setMetrics(@Nullable Metrics metrics) {
        this.metrics = metrics == null ? new Metrics() : metrics;
    }

    /**
     * The metrics settings of the OpenTelemetry test support.
     */
    @ConfigurationProperties("metrics")
    public static class Metrics implements Toggleable {

        private boolean enabled = DEFAULT_ENABLED;

        @Override
        public boolean isEnabled() {
            return enabled;
        }

        /**
         * Registers the in-memory metric reader with the meter provider. Default {@value #DEFAULT_ENABLED}.
         *
         * @param enabled whether the in-memory metric reader is registered
         */
        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }
    }
}
