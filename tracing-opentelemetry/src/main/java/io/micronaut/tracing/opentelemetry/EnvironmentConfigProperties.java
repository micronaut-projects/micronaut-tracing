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

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.convert.ArgumentConversionContext;
import io.micronaut.core.convert.ConversionContext;
import io.micronaut.core.convert.format.MapFormat;
import io.micronaut.core.naming.conventions.StringConvention;
import io.micronaut.core.type.Argument;
import io.micronaut.inject.annotation.MutableAnnotationMetadata;
import io.micronaut.core.value.PropertyResolver;
import io.opentelemetry.common.ComponentLoader;
import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties;
import io.opentelemetry.sdk.autoconfigure.spi.internal.DefaultConfigProperties;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * OpenTelemetry {@link ConfigProperties} that add what the flat OpenTelemetry properties cannot express to the
 * properties OpenTelemetry resolved itself.
 *
 * <p>{@link DefaultOpenTelemetryFactory} supplies the Micronaut {@code otel} properties to OpenTelemetry, so
 * scalar and list properties are read from OpenTelemetry: with its validation, and with the changes of
 * properties customizers, system properties and environment variables.</p>
 *
 * <p>Map properties also accept nested configuration ({@code otel.exporter.otlp.headers.Authorization: ...}),
 * which is read with {@link MapFormat} so keys keep their case and dots, and both shapes at once. A map property
 * whose OpenTelemetry value is not the one supplied from the Micronaut environment (a properties customizer,
 * a system property or an environment variable set it) is read from OpenTelemetry.</p>
 *
 * @since 8.4.0
 */
@Internal
final class EnvironmentConfigProperties implements ConfigProperties {

    private static final String OTEL_PREFIX = "otel.";
    private static final String SERVICE_NAME = "otel.service.name";
    private static final String RESOURCE_ATTRIBUTES = "otel.resource.attributes";
    private static final String SERVICE_NAME_ATTRIBUTE = "service.name";
    private static final ArgumentConversionContext<Map<String, String>> FLAT_MAP = flatMapContext();

    private final PropertyResolver environment;
    private final ConfigProperties fallback;
    private final Map<String, String> supplied;
    private final Set<String> merged;
    @Nullable
    private final String applicationName;
    @Nullable
    private final String defaultServiceName;

    /**
     * @param environment The Micronaut environment
     * @param fallback The properties OpenTelemetry resolved
     * @param supplied The properties supplied to OpenTelemetry from the Micronaut environment
     * @param merged The map properties OpenTelemetry resolved with the nested entries added
     * @param applicationName The application name, the default service name
     * @param defaultServiceName The application name instance supplied to the properties customizers as the
     *                           service name, if it was
     */
    EnvironmentConfigProperties(PropertyResolver environment, ConfigProperties fallback, Map<String, String> supplied,
                                Set<String> merged, @Nullable String applicationName,
                                @Nullable String defaultServiceName) {
        this.environment = environment;
        this.fallback = fallback;
        this.supplied = supplied;
        this.merged = merged;
        this.applicationName = applicationName;
        this.defaultServiceName = defaultServiceName;
    }

    @Override
    @Nullable
    public String getString(String name) {
        String value = resolved(name).getString(name);
        // the identity of the default: the same name returned by a properties customizer is explicit
        if (SERVICE_NAME.equals(name) && (isBlank(value) || value == defaultServiceName)) {
            // a service.name resource attribute applies when otel.service.name is not set
            return hasServiceNameAttribute() ? null : applicationName;
        }
        return value;
    }

    @Override
    @Nullable
    public Boolean getBoolean(String name) {
        return resolved(name).getBoolean(name);
    }

    @Override
    @Nullable
    public Integer getInt(String name) {
        return resolved(name).getInt(name);
    }

    @Override
    @Nullable
    public Long getLong(String name) {
        return resolved(name).getLong(name);
    }

    @Override
    @Nullable
    public Double getDouble(String name) {
        return resolved(name).getDouble(name);
    }

    @Override
    @Nullable
    public Duration getDuration(String name) {
        return resolved(name).getDuration(name);
    }

    @Override
    public List<String> getList(String name) {
        return resolved(name).getList(name);
    }

    @Override
    public Map<String, String> getMap(String name) {
        if (merged.contains(name) || !Objects.equals(supplied.get(name), fallback.getString(name))) {
            // with the nested entries added, or set by a properties customizer, a system property or an
            // environment variable
            return fallback.getMap(name);
        }
        Map<String, String> map = environmentMap(environment, name);
        return map != null ? map : fallback.getMap(name);
    }

    /**
     * The map a property has in the Micronaut environment: the OpenTelemetry string format
     * ({@code otel.exporter.otlp.headers=Authorization=Bearer token}), nested configuration or a YAML map
     * ({@code otel.exporter.otlp.headers.Authorization}), or both at once, with the nested entries added to, and
     * overriding, the string entries.
     *
     * @param environment The Micronaut environment
     * @param name The property name
     * @return The map, or {@code null} if the environment does not set the property
     */
    @Nullable
    private static Map<String, String> environmentMap(PropertyResolver environment, String name) {
        Map<String, String> nested = environment.getProperty(name, FLAT_MAP).orElse(null);
        if (nested != null && !nested.isEmpty()) {
            return nested;
        }
        String value = environment.getProperty(name, String.class).orElse(null);
        if (value == null) {
            return null;
        }
        Map<String, String> map = new LinkedHashMap<>(
            DefaultConfigProperties.createFromMap(Collections.singletonMap(name, value)).getMap(name)
        );
        environment.getProperties(name, StringConvention.RAW)
            .forEach((key, nestedValue) -> map.put(key, String.valueOf(nestedValue)));
        return map;
    }

    @Override
    public ComponentLoader getComponentLoader() {
        return fallback.getComponentLoader();
    }

    /**
     * OpenTelemetry resolves the {@code otel} properties, supplied from the Micronaut environment. Other
     * properties, read by an SPI implementation such as a resource provider, come from the Micronaut environment
     * when OpenTelemetry does not set them, and are converted the OpenTelemetry way.
     */
    private ConfigProperties resolved(String name) {
        if (name.startsWith(OTEL_PREFIX) || fallback.getString(name) != null) {
            return fallback;
        }
        return environment.getProperty(name, String.class)
            .<ConfigProperties>map(value -> DefaultConfigProperties.createFromMap(Collections.singletonMap(name, value)))
            .orElse(fallback);
    }

    private boolean hasServiceNameAttribute() {
        return !isBlank(getMap(RESOURCE_ATTRIBUTES).get(SERVICE_NAME_ATTRIBUTE));
    }

    private static boolean isBlank(@Nullable String value) {
        return value == null || value.isBlank();
    }

    private static ArgumentConversionContext<Map<String, String>> flatMapContext() {
        MutableAnnotationMetadata metadata = new MutableAnnotationMetadata();
        metadata.addAnnotation(MapFormat.class.getName(), Map.of(
            "transformation", MapFormat.MapTransformation.FLAT,
            "keyFormat", StringConvention.RAW
        ));
        return ConversionContext.of(Argument.mapOf(String.class, String.class)).with(metadata);
    }
}
