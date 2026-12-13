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
package io.micronaut.tracing.opentelemetry.instrument.scheduling;

import io.micronaut.context.annotation.Requires;
import io.micronaut.scheduling.annotation.Async;
import io.micronaut.scheduling.annotation.Scheduled;
import io.opentelemetry.api.trace.Span;
import jakarta.inject.Singleton;

/**
 * A void scheduled method that runs asynchronously on an executor that does not propagate the context, and fails.
 */
@Requires(property = "spec.name", value = "ScheduledSpanSpec")
@Requires(property = "spec.non-propagating-executor")
@Singleton
public class NonPropagatingAsyncVoidScheduledJavaJob {

    static final String EXECUTOR = "non-propagating";

    volatile String spanId;

    @Scheduled(fixedDelay = "1h", initialDelay = "10ms")
    @Async(EXECUTOR)
    public void run() {
        spanId = Span.current().getSpanContext().getSpanId();
        throw new IllegalStateException("void failure without propagation");
    }
}
