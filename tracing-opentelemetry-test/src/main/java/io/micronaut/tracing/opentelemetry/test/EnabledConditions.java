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

import io.micronaut.context.condition.Condition;
import io.micronaut.context.condition.ConditionContext;
import io.micronaut.core.annotation.Internal;

/**
 * Conditions on the boolean settings of the test support. They convert the property values as
 * {@link OpenTelemetryTestConfiguration} binds them, so a setting such as {@code FALSE} disables a bean
 * just as it disables the configuration; a string comparison in {@code @Requires} is case-sensitive.
 *
 * @since 8.4.0
 */
@Internal
public final class EnabledConditions {

    private EnabledConditions() {
    }

    private static boolean enabled(ConditionContext<?> context, String property) {
        return context.getProperty(property, Boolean.class).orElse(true);
    }

    /**
     * Requires {@value OpenTelemetryTestFactory#ENABLED} to be absent or {@code true}.
     */
    @Internal
    public static final class Module implements Condition {
        @Override
        public boolean matches(ConditionContext context) {
            return enabled(context, OpenTelemetryTestFactory.ENABLED);
        }
    }

    /**
     * Requires {@value OpenTelemetryTestFactory#METRICS_ENABLED} to be absent or {@code true}.
     */
    @Internal
    public static final class Metrics implements Condition {
        @Override
        public boolean matches(ConditionContext context) {
            return enabled(context, OpenTelemetryTestFactory.METRICS_ENABLED);
        }
    }

    /**
     * Requires {@value OpenTelemetryTestFactory#RESET_BEFORE_EACH} to be absent or {@code true}.
     */
    @Internal
    public static final class ResetBeforeEach implements Condition {
        @Override
        public boolean matches(ConditionContext context) {
            return enabled(context, OpenTelemetryTestFactory.RESET_BEFORE_EACH);
        }
    }
}
