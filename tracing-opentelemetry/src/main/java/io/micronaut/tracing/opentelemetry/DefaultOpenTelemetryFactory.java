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
package io.micronaut.tracing.opentelemetry;

import io.micronaut.context.annotation.Factory;
import io.micronaut.context.env.Environment;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.naming.conventions.StringConvention;
import io.micronaut.runtime.ApplicationConfiguration;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.TracerProvider;
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdk;
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdkBuilder;
import io.opentelemetry.sdk.autoconfigure.internal.AutoConfigureUtil;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigurationException;
import io.opentelemetry.sdk.autoconfigure.spi.internal.DefaultConfigProperties;
import io.opentelemetry.sdk.trace.IdGenerator;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Registers an OpenTelemetry bean.
 *
 * @author Nemanja Mikic
 * @since 4.2.0
 */
@Factory
public class DefaultOpenTelemetryFactory {

    private static final String RESOURCE_ATTRIBUTES_KEY = "otel.resource.attributes";
    private static final String SERVICE_NAME_KEY = "otel.service.name";
    private static final String SERVICE_NAME_ATTRIBUTE = "service.name";
    private static final String DEFAULT_TRACES_EXPORTER = "otel.traces.exporter";
    private static final String DEFAULT_METRICS_EXPORTER = "otel.metrics.exporter";
    private static final String DEFAULT_LOGS_EXPORTER = "otel.logs.exporter";
    private static final String REGISTER_GLOBAL = "otel.register.global";
    private static final String NONE = "none";
    /**
     * The map properties whose nested configuration properties customizers see.
     */
    private static final List<String> MAP_PROPERTIES = List.of(
        RESOURCE_ATTRIBUTES_KEY,
        "otel.exporter.otlp.headers",
        "otel.exporter.otlp.traces.headers",
        "otel.exporter.otlp.metrics.headers",
        "otel.exporter.otlp.logs.headers",
        "otel.instrumentation.common.peer-service-mapping"
    );

    /**
     * The OpenTelemetry bean with default values.
     *
     * @param applicationConfiguration the {@link ApplicationConfiguration}
     * @param environment              the environment property resolver
     * @param idGenerator              the {@link IdGenerator}
     * @param spanProcessor            the {@link SpanProcessor}
     * @param resourceProvider         Resource Provider
     * @param sampler                  sampler
     * @param builderCustomizers       optional builder customizer beans
     * @return the OpenTelemetry bean with default values
     */
    @Singleton
    protected OpenTelemetry defaultOpenTelemetry(ApplicationConfiguration applicationConfiguration,
                                                 Environment environment,
                                                 @Nullable IdGenerator idGenerator,
                                                 @Nullable SpanProcessor spanProcessor,
                                                 @Nullable ResourceProvider resourceProvider,
                                                 @Nullable Sampler sampler,
                                                 Collection<OpenTelemetryBuilderCustomizer> builderCustomizers) {

        OpenTelemetry existingGlobalOpenTelemetry = existingGlobalOpenTelemetry();
        if (existingGlobalOpenTelemetry != null) {
            return existingGlobalOpenTelemetry;
        }

        // The Micronaut otel properties, so that properties customizers see them and OpenTelemetry validates
        // them. EnvironmentConfigProperties adds the nested map properties the flat keys cannot express.
        Map<String, String> otel = resolveOtelProperties(environment);
        otel.putIfAbsent(DEFAULT_TRACES_EXPORTER, NONE);
        otel.putIfAbsent(DEFAULT_METRICS_EXPORTER, NONE);
        otel.putIfAbsent(DEFAULT_LOGS_EXPORTER, NONE);
        Map<String, String> supplied = Collections.unmodifiableMap(otel);
        String applicationName = applicationConfiguration.getName().orElse(null);
        // the map properties with nested entries added for the properties customizers
        Map<String, String> merged = new ConcurrentHashMap<>();

        AutoConfiguredOpenTelemetrySdkBuilder sdk = AutoConfigureUtil.setConfigPropertiesCustomizer(
            AutoConfiguredOpenTelemetrySdk.builder(),
            config -> new EnvironmentConfigProperties(environment, config, supplied, merged.keySet(), applicationName)
        );

        if (environment.getProperty(REGISTER_GLOBAL, Boolean.class, false) && !GlobalOpenTelemetry.isSet()) {
            sdk.setResultAsGlobal();
        }

        sdk.addResourceCustomizer((resource, config) -> {
                if (resourceProvider != null) {
                    resource = resource.merge(resourceProvider.resource());
                }
                return resource;
            })
            .addPropertiesSupplier(() -> supplied)
            // before the properties customizers of the application, after system properties and environment variables
            .addPropertiesCustomizer(config -> {
                Map<String, String> overrides = nestedMapProperties(environment, config);
                merged.putAll(overrides);
                if (applicationName != null && isBlank(config.getString(SERVICE_NAME_KEY))
                    && !hasServiceNameAttribute(config, overrides) && !hasServiceNameAttribute(environment)) {
                    // the default service name, set for the properties customizers of the application as if it was
                    // configured: as otel.service.name, it takes precedence over a service.name resource attribute,
                    // so a customizer that sets another service name returns otel.service.name
                    overrides.put(SERVICE_NAME_KEY, applicationName);
                }
                return overrides;
            })
            .addTracerProviderCustomizer((tracerProviderBuilder, ignored) -> {
                    if (idGenerator != null) {
                        tracerProviderBuilder.setIdGenerator(idGenerator);
                    }
                    if (spanProcessor != null) {
                        tracerProviderBuilder.addSpanProcessor(spanProcessor);
                    }
                    if (sampler != null) {
                        tracerProviderBuilder.setSampler(sampler);
                    }

                    return tracerProviderBuilder;
                }
            );

        for (OpenTelemetryBuilderCustomizer customizer : builderCustomizers) {
            customizer.configure(sdk);
        }

        return sdk.build().getOpenTelemetrySdk();
    }

    @Nullable
    private OpenTelemetry existingGlobalOpenTelemetry() {
        if (!GlobalOpenTelemetry.isSet()) {
            return null;
        }

        OpenTelemetry globalOpenTelemetry = GlobalOpenTelemetry.get();
        return globalOpenTelemetry.getTracerProvider() == TracerProvider.noop() ? null : globalOpenTelemetry;
    }

    private static Map<String, String> resolveOtelProperties(Environment environment) {
        Map<String, String> otel = new HashMap<>();
        environment.getProperties("otel", StringConvention.RAW).forEach((key, value) -> {
            String name = "otel." + normalizeOtelProperty(key);
            String otelValue = otelValue(name, value);
            if (otelValue != null) {
                otel.putIfAbsent(name, otelValue);
            }
        });
        environment.getProperty(RESOURCE_ATTRIBUTES_KEY, String.class).ifPresent(attributes ->
            otel.putIfAbsent(RESOURCE_ATTRIBUTES_KEY, attributes)
        );
        return otel;
    }

    /**
     * Adds the nested map entries of the Micronaut environment to the map properties resolved by OpenTelemetry,
     * system properties and environment variables included, so that properties customizers see them, and a value
     * they return replaces them. A value that is not a valid map stays as it is, so that a properties customizer
     * can still replace it.
     *
     * @param environment The Micronaut environment
     * @param config      The properties resolved by OpenTelemetry
     * @return The map properties with their nested entries
     */
    private static Map<String, String> nestedMapProperties(Environment environment, ConfigProperties config) {
        Map<String, String> overrides = new HashMap<>();
        for (String name : MAP_PROPERTIES) {
            Map<String, Object> nested = environment.getProperties(name, StringConvention.RAW);
            if (nested.isEmpty()) {
                continue;
            }
            Map<String, String> map;
            try {
                map = new LinkedHashMap<>(config.getMap(name));
            } catch (ConfigurationException e) {
                continue;
            }
            nested.forEach((key, value) -> map.put(key, String.valueOf(value)));
            String value = otelMapValue(name, map);
            if (value != null && !value.equals(config.getString(name))) {
                overrides.put(name, value);
            }
        }
        return overrides;
    }

    /**
     * @return The map in the OpenTelemetry format, or {@code null} if the format cannot express it, for example a
     * value with a comma
     */
    @Nullable
    private static String otelMapValue(String name, Map<String, String> map) {
        String value = map.entrySet().stream()
            .map(entry -> entry.getKey() + "=" + entry.getValue())
            .collect(Collectors.joining(","));
        try {
            Map<String, String> parsed = DefaultConfigProperties.createFromMap(Collections.singletonMap(name, value)).getMap(name);
            return parsed.equals(map) ? value : null;
        } catch (ConfigurationException e) {
            return null;
        }
    }

    /**
     * @return whether the resource attributes of the Micronaut environment have a service name, also when they
     * cannot be supplied to OpenTelemetry in its format, for example with a value that has a comma
     */
    private static boolean hasServiceNameAttribute(Environment environment) {
        try {
            Map<String, String> attributes = EnvironmentConfigProperties.environmentMap(environment, RESOURCE_ATTRIBUTES_KEY);
            return attributes != null && !isBlank(attributes.get(SERVICE_NAME_ATTRIBUTE));
        } catch (ConfigurationException e) {
            return false;
        }
    }

    private static boolean hasServiceNameAttribute(ConfigProperties config, Map<String, String> overrides) {
        String attributes = overrides.get(RESOURCE_ATTRIBUTES_KEY);
        try {
            Map<String, String> map = attributes != null
                ? DefaultConfigProperties.createFromMap(Collections.singletonMap(RESOURCE_ATTRIBUTES_KEY, attributes)).getMap(RESOURCE_ATTRIBUTES_KEY)
                : config.getMap(RESOURCE_ATTRIBUTES_KEY);
            return !isBlank(map.get(SERVICE_NAME_ATTRIBUTE));
        } catch (ConfigurationException e) {
            return false;
        }
    }

    private static boolean isBlank(@Nullable String value) {
        return value == null || value.isBlank();
    }

    private static String normalizeOtelProperty(String property) {
        return property.toLowerCase(Locale.ENGLISH).replace('_', '.');
    }

    /**
     * @return The value in the OpenTelemetry format, or {@code null} for a map the format cannot express, which is
     * then read from the Micronaut environment
     */
    @Nullable
    private static String otelValue(String name, Object value) {
        // a YAML list, for example otel.propagators: [tracecontext, baggage], in the OpenTelemetry list format
        if (value instanceof Collection<?> collection) {
            return collection.stream().map(String::valueOf).collect(Collectors.joining(","));
        }
        // a map at the key of a map property, for example otel.resource.attributes: {region: west}
        if (value instanceof Map<?, ?> map) {
            Map<String, String> entries = new LinkedHashMap<>();
            map.forEach((key, entry) -> entries.put(String.valueOf(key), String.valueOf(entry)));
            return otelMapValue(name, entries);
        }
        return String.valueOf(value);
    }

    /**
     * Reset OpenTelemetry, if it's running in test mode.
     *
     * @param environment The environment
     */
    @PreDestroy
    void resetForTest(Environment environment) {
        if (environment.getActiveNames().contains(Environment.TEST)) {
            GlobalOpenTelemetry.resetForTest();
        }
    }

}
