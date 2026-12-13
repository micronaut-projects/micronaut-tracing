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
import io.micronaut.tracing.annotation.NewSpan;
import io.opentelemetry.api.trace.Span;
import jakarta.inject.Singleton;

/**
 * A void scheduled method that runs asynchronously in a span of its own.
 */
@Requires(property = "spec.name", value = "ScheduledSpanSpec")
@Singleton
public class AsyncNewSpanScheduledJavaJob {

    static final long DELAY_MILLIS = 200;

    volatile String spanId;
    volatile String threadName;

    @Scheduled(fixedDelay = "1h", initialDelay = "10ms")
    @Async
    @NewSpan("async-work")
    public void run() throws InterruptedException {
        spanId = Span.current().getSpanContext().getSpanId();
        threadName = Thread.currentThread().getName();
        Thread.sleep(DELAY_MILLIS);
    }
}
