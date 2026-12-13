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
package io.micronaut.tracing.opentelemetry.instrument.http.server;

import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpRequest;
import io.micronaut.web.router.RouteAttributes;
import io.micronaut.web.router.RouteInfo;
import jakarta.inject.Singleton;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Decides whether a request is handled by a Micronaut management endpoint that is not traced. The decision is
 * made from the route the request matched, so only the routes of the {@code @Endpoint} beans are excluded,
 * whatever their path (base path, context path, endpoint path, management port), and an application controller
 * whose path overlaps an endpoint path is still traced. The annotation is referenced by name, so
 * micronaut-management is not needed on the classpath.
 *
 * @since 8.4.0
 */
@Internal
@Singleton
final class ManagementEndpointExclusions {

    private static final String ENDPOINT = "io.micronaut.management.endpoint.annotation.Endpoint";
    private static final String ID = "id";

    private final boolean exclude;
    private final List<String> traced;
    /**
     * Whether the routes declared by a type are excluded: the routes of a type all have the same endpoint.
     */
    private final Map<Class<?>, Boolean> excludedTypes = new ConcurrentHashMap<>();

    /**
     * @param config The HTTP server tracing configuration
     */
    ManagementEndpointExclusions(@Nullable OpenTelemetryHttpServerTracingConfig config) {
        this.exclude = config == null ? OpenTelemetryHttpServerTracingConfig.DEFAULT_EXCLUDE_MANAGEMENT_ENDPOINTS : config.isExcludeManagementEndpoints();
        this.traced = config == null ? List.of() : config.getTracedManagementEndpoints();
    }

    /**
     * @param request The request, after the route matching
     * @return whether the request is handled by a management endpoint that is not traced
     */
    boolean isExcluded(HttpRequest<?> request) {
        if (!exclude) {
            return false;
        }
        RouteInfo<?> route = RouteAttributes.getRouteInfo(request).orElse(null);
        if (route == null) {
            return false;
        }
        Class<?> declaringType = route.getDeclaringType();
        Boolean excluded = excludedTypes.get(declaringType);
        if (excluded == null) {
            excluded = isExcludedEndpoint(route.getAnnotationMetadata());
            excludedTypes.put(declaringType, excluded);
        }
        return excluded;
    }

    private boolean isExcludedEndpoint(AnnotationMetadata metadata) {
        if (!metadata.hasStereotype(ENDPOINT)) {
            return false;
        }
        String id = metadata.stringValue(ENDPOINT)
            .or(() -> metadata.stringValue(ENDPOINT, ID))
            .orElse(null);
        return id == null || !traced.contains(id);
    }
}
