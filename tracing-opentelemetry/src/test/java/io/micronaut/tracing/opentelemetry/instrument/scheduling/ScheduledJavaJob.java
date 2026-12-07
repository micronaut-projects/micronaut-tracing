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
import io.micronaut.scheduling.annotation.Scheduled;
import io.opentelemetry.api.trace.Span;
import jakarta.inject.Singleton;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Requires(property = "spec.name", value = "ScheduledSpanSpec")
@Singleton
public class ScheduledJavaJob {

    final AtomicInteger ticks = new AtomicInteger();
    final AtomicInteger failures = new AtomicInteger();
    final Set<String> traceIds = ConcurrentHashMap.newKeySet();
    final Set<String> spanIds = ConcurrentHashMap.newKeySet();

    @Scheduled(fixedDelay = "50ms")
    public void tick() {
        traceIds.add(Span.current().getSpanContext().getTraceId());
        spanIds.add(Span.current().getSpanContext().getSpanId());
        ticks.incrementAndGet();
    }

    @Scheduled(fixedRate = "50ms", initialDelay = "10ms")
    public void fail() {
        failures.incrementAndGet();
        throw new IllegalStateException("boom");
    }
}
