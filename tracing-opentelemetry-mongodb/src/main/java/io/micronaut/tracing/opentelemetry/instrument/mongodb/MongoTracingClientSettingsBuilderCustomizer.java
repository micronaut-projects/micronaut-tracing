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
package io.micronaut.tracing.opentelemetry.instrument.mongodb;

import com.mongodb.MongoClientSettings;
import com.mongodb.ServerAddress;
import com.mongodb.connection.ClusterSettings;
import com.mongodb.event.CommandListener;
import io.micronaut.configuration.mongo.core.AbstractMongoConfiguration;
import io.micronaut.configuration.mongo.core.MongoClientSettingsBuilderCustomizer;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.reflect.ClassUtils;
import io.opentelemetry.instrumentation.mongo.v3_1.MongoTelemetry;
import jakarta.inject.Singleton;

import java.util.ArrayList;
import java.util.List;

/**
 * Adds the OpenTelemetry MongoDB {@link CommandListener} to the {@link MongoClientSettings} of every
 * MongoDB client created by Micronaut MongoDB: the default client and the clients of named servers,
 * for both the synchronous and the reactive streams drivers.
 *
 * @since 8.4.0
 */
@Internal
@Singleton
final class MongoTracingClientSettingsBuilderCustomizer implements MongoClientSettingsBuilderCustomizer {

    private static final ClassLoader CLASS_LOADER = MongoTracingClientSettingsBuilderCustomizer.class.getClassLoader();
    private static final boolean REACTIVE_DRIVER_PRESENT =
        ClassUtils.isPresent("com.mongodb.reactivestreams.client.ReactiveContextProvider", CLASS_LOADER)
            && ClassUtils.isPresent("reactor.core.CoreSubscriber", CLASS_LOADER);
    private static final boolean SYNCHRONOUS_DRIVER_PRESENT =
        ClassUtils.isPresent("com.mongodb.client.SynchronousContextProvider", CLASS_LOADER);

    private final MongoTelemetry telemetry;

    MongoTracingClientSettingsBuilderCustomizer(MongoTelemetryConfiguration configuration) {
        this.telemetry = configuration.build();
    }

    @Override
    public void customize(AbstractMongoConfiguration configuration, MongoClientSettings.Builder clientSettings) {
        List<ServerAddress> seeds = seeds(clientSettings);
        CommandListener listener = seeds == null
            ? telemetry.createCommandListener()
            : telemetry.createCommandListener(seeds);
        clientSettings.addCommandListener(new ContextPropagatingCommandListener(listener));
        // the reactive streams driver notifies the listener on its own threads: capture the caller's
        // context in the request context of the operations, unless the application set a provider
        if (REACTIVE_DRIVER_PRESENT && clientSettings.build().getContextProvider() == null) {
            clientSettings.contextProvider(TracingReactiveContextProvider.create(SYNCHRONOUS_DRIVER_PRESENT));
        }
    }

    /**
     * The configured seeds let the stable database conventions derive {@code server.address} and
     * {@code server.port}. A {@code mongodb+srv} connection keeps its DNS name in the SRV host and
     * leaves the hosts at their {@code localhost} default, so it has no seeds to report.
     *
     * @param clientSettings The client settings
     * @return The seeds of the cluster, or {@code null} for an SRV connection
     */
    static @Nullable List<ServerAddress> seeds(MongoClientSettings.Builder clientSettings) {
        List<ClusterSettings> cluster = new ArrayList<>(1);
        clientSettings.applyToClusterSettings(builder -> cluster.add(builder.build()));
        ClusterSettings settings = cluster.get(0);
        return settings.getSrvHost() == null ? settings.getHosts() : null;
    }
}
