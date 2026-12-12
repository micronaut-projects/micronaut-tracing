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

    private static final String SERVICE_NAME = "otel.service.name";
    private static final String RESOURCE_ATTRIBUTES = "otel.resource.attributes";
    private static final String SERVICE_NAME_ATTRIBUTE = "service.name";
    private static final ArgumentConversionContext<Map<String, String>> FLAT_MAP = flatMapContext();

    private final PropertyResolver environment;
    private final ConfigProperties fallback;
    private final Map<String, String> supplied;
    @Nullable
    private final String applicationName;

    /**
     * @param environment The Micronaut environment
     * @param fallback The properties OpenTelemetry resolved
     * @param supplied The properties supplied to OpenTelemetry from the Micronaut environment
     * @param applicationName The application name, the default service name
     */
    EnvironmentConfigProperties(PropertyResolver environment, ConfigProperties fallback, Map<String, String> supplied,
                                @Nullable String applicationName) {
        this.environment = environment;
        this.fallback = fallback;
        this.supplied = supplied;
        this.applicationName = applicationName;
    }

    @Override
    @Nullable
    public String getString(String name) {
        String value = fallback.getString(name);
        if (SERVICE_NAME.equals(name) && isBlank(value)) {
            // a service.name resource attribute applies when otel.service.name is not set
            return hasServiceNameAttribute() ? null : applicationName;
        }
        return value;
    }

    @Override
    @Nullable
    public Boolean getBoolean(String name) {
        return fallback.getBoolean(name);
    }

    @Override
    @Nullable
    public Integer getInt(String name) {
        return fallback.getInt(name);
    }

    @Override
    @Nullable
    public Long getLong(String name) {
        return fallback.getLong(name);
    }

    @Override
    @Nullable
    public Double getDouble(String name) {
        return fallback.getDouble(name);
    }

    @Override
    @Nullable
    public Duration getDuration(String name) {
        return fallback.getDuration(name);
    }

    @Override
    public List<String> getList(String name) {
        return fallback.getList(name);
    }

    @Override
    public Map<String, String> getMap(String name) {
        if (!Objects.equals(supplied.get(name), fallback.getString(name))) {
            // set by a properties customizer, a system property or an environment variable
            return fallback.getMap(name);
        }
        // nested configuration or a YAML map, for example otel.exporter.otlp.headers.Authorization
        Map<String, String> nested = environment.getProperty(name, FLAT_MAP).orElse(null);
        if (nested != null && !nested.isEmpty()) {
            return nested;
        }
        // the OpenTelemetry string format, for example otel.exporter.otlp.headers=Authorization=Bearer token
        String value = environment.getProperty(name, String.class).orElse(null);
        if (value == null) {
            return fallback.getMap(name);
        }
        Map<String, String> map = new LinkedHashMap<>(
            DefaultConfigProperties.createFromMap(Collections.singletonMap(name, value)).getMap(name)
        );
        // both shapes at once: nested keys are added to, and override, the string entries
        environment.getProperties(name, StringConvention.RAW)
            .forEach((key, nestedValue) -> map.put(key, String.valueOf(nestedValue)));
        return map;
    }

    @Override
    public ComponentLoader getComponentLoader() {
        return fallback.getComponentLoader();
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
