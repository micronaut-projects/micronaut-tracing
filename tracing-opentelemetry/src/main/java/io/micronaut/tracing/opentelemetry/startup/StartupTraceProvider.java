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

import io.micronaut.context.BeanResolutionTracer;
import io.micronaut.context.BeanResolutionTracerProvider;
import io.micronaut.context.env.Environment;
import io.micronaut.core.annotation.Internal;

import java.util.Set;

/**
 * Activates {@link StartupTraceRecorder}: in the {@code dev} environment, or when the discovery of bean
 * resolution tracers is enabled ({@code -Dmicronaut.inject.trace.tracers=true}). The system property
 * {@value #ENABLED_PROPERTY} set to {@code false} disables it, also in the {@code dev} environment.
 *
 * <p>Registered with {@code META-INF/services/io.micronaut.context.BeanResolutionTracerProvider}.</p>
 *
 * @author Graeme Rocher
 * @since 8.4.0
 */
@Internal
public final class StartupTraceProvider implements BeanResolutionTracerProvider {

    /**
     * The system property that disables the startup trace when set to {@code false}.
     */
    public static final String ENABLED_PROPERTY = "micronaut.tracing.startup.enabled";

    @Override
    public boolean isEnabled(Activation activation) {
        return activates(activation.getEnvironmentNames(), activation.isDiscoveryEnabled());
    }

    @Override
    public BeanResolutionTracer createTracer(Activation activation) {
        return new StartupTraceRecorder();
    }

    /**
     * @param environmentNames the active environment names of the context
     * @param discoveryEnabled whether the discovery of bean resolution tracers is enabled for the context
     * @return whether the startup trace activates for a context with the given environment names and discovery
     */
    static boolean activates(Set<String> environmentNames, boolean discoveryEnabled) {
        if ("false".equalsIgnoreCase(System.getProperty(ENABLED_PROPERTY))) {
            return false;
        }
        return discoveryEnabled || environmentNames.contains(Environment.DEVELOPMENT);
    }
}
