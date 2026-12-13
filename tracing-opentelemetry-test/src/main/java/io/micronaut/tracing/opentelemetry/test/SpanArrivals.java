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

import io.micronaut.core.annotation.Internal;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Records when each span reached the in-memory span exporter, so that {@link TestSpans#awaitSpans(int, java.time.Duration)}
 * accepts a span exported before its deadline even when the waiting thread resumes after it. Registered after the
 * processor that exports to the in-memory span exporter.
 *
 * @since 8.4.0
 */
@Internal
final class SpanArrivals implements SpanProcessor {

    private final Map<String, Long> arrivals = new ConcurrentHashMap<>();
    private final LongSupplier nanoTime;

    SpanArrivals() {
        this(System::nanoTime);
    }

    SpanArrivals(LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
    }

    @Override
    public void onStart(Context parentContext, ReadWriteSpan span) {
        // only the end of a span is recorded
    }

    @Override
    public boolean isStartRequired() {
        return false;
    }

    @Override
    public void onEnd(ReadableSpan span) {
        record(key(span.getSpanContext().getTraceId(), span.getSpanContext().getSpanId()), nanoTime.getAsLong());
    }

    @Override
    public boolean isEndRequired() {
        return true;
    }

    /**
     * @param span     an exported span
     * @param deadline the deadline, in {@link System#nanoTime()} units
     * @return whether the span was recorded as exported no later than the deadline
     */
    boolean arrivedBy(SpanData span, long deadline) {
        Long arrival = arrivals.get(key(span.getTraceId(), span.getSpanId()));
        return arrival != null && arrival - deadline <= 0;
    }

    /**
     * Records the spans as exported no later than the given time.
     *
     * @param spans    exported spans
     * @param nanoTime the time, in {@link System#nanoTime()} units
     */
    void recordSeen(List<SpanData> spans, long nanoTime) {
        for (SpanData span : spans) {
            record(key(span.getTraceId(), span.getSpanId()), nanoTime);
        }
    }

    /**
     * Discards the recorded arrivals.
     */
    void reset() {
        arrivals.clear();
    }

    /**
     * Keeps the earliest time a span was seen exported, whichever of the processor and a poll of the exporter
     * saw it first.
     */
    private void record(String key, long nanoTime) {
        arrivals.merge(key, nanoTime, (recorded, latest) -> latest - recorded < 0 ? latest : recorded);
    }

    private static String key(String traceId, String spanId) {
        return traceId + '/' + spanId;
    }
}
