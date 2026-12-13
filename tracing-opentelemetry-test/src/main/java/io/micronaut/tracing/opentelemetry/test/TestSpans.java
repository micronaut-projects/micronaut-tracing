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

import io.micronaut.core.annotation.NonNull;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.testing.assertj.TracesAssert;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.LockSupport;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/**
 * Access to the spans captured by the in-memory span exporter, for use from Spock or JUnit tests.
 *
 * <p>For richer assertions use {@link #assertTraces()}, which returns OpenTelemetry's AssertJ
 * {@link TracesAssert}, or {@code io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions} directly
 * on the {@link SpanData} returned here.</p>
 *
 * @since 8.4.0
 */
@Singleton
public final class TestSpans {

    /**
     * The timeout used by {@link #awaitSpans(int)}.
     */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);

    private static final long POLL_NANOS = Duration.ofMillis(10).toNanos();

    private final InMemorySpanExporter exporter;
    private final SpanArrivals arrivals;
    private final LongSupplier nanoTime;
    private final LongConsumer park;

    /**
     * Spans that this instance does not see exported count for {@link #awaitSpans(int, Duration)} when they are
     * already exported as the wait starts, or found before its deadline.
     *
     * @param exporter the in-memory span exporter
     */
    public TestSpans(InMemorySpanExporter exporter) {
        this(exporter, new SpanArrivals());
    }

    /**
     * @param exporter the in-memory span exporter
     * @param arrivals the arrivals of the spans at the exporter
     */
    @Inject
    TestSpans(InMemorySpanExporter exporter, SpanArrivals arrivals) {
        this(exporter, arrivals, System::nanoTime, LockSupport::parkNanos);
    }

    /**
     * @param exporter the in-memory span exporter
     * @param arrivals the arrivals of the spans at the exporter
     * @param nanoTime the clock of {@link #awaitSpans(int, Duration)}
     * @param park     waits for at most the given nanoseconds
     */
    TestSpans(InMemorySpanExporter exporter, SpanArrivals arrivals, LongSupplier nanoTime, LongConsumer park) {
        this.exporter = exporter;
        this.arrivals = arrivals;
        this.nanoTime = nanoTime;
        this.park = park;
    }

    /**
     * @return the underlying in-memory span exporter
     */
    @NonNull
    public InMemorySpanExporter exporter() {
        return exporter;
    }

    /**
     * @return the spans finished so far, in the order they ended
     */
    @NonNull
    public List<SpanData> finishedSpans() {
        return exporter.getFinishedSpanItems();
    }

    /**
     * Discards the captured spans.
     */
    public void reset() {
        exporter.reset();
        arrivals.reset();
    }

    /**
     * Waits up to {@link #DEFAULT_TIMEOUT} until at least {@code count} spans have finished.
     *
     * @param count the minimum number of spans
     * @return the finished spans
     * @throws AssertionError if fewer spans finished in time
     */
    @NonNull
    public List<SpanData> awaitSpans(int count) {
        return awaitSpans(count, DEFAULT_TIMEOUT);
    }

    /**
     * Waits until at least {@code count} spans have finished. A span exported to the in-memory span exporter by
     * the deadline counts even when the waiting thread resumes after the deadline, and a span exported after it
     * does not.
     *
     * @param count   the minimum number of spans
     * @param timeout how long to wait
     * @return the finished spans
     * @throws AssertionError if fewer spans finished in time
     */
    @NonNull
    public List<SpanData> awaitSpans(int count, @NonNull Duration timeout) {
        // the spans exported before the wait starts count, whether or not their export was recorded, as with a
        // TestSpans created for an exporter it does not track: the snapshot is taken before the clock starts
        List<SpanData> baseline = finishedSpans();
        long start = nanoTime.getAsLong();
        long deadline = start + timeout.toNanos();
        arrivals.recordIfAbsent(baseline, start);
        while (true) {
            List<SpanData> spans = finishedSpans();
            long now = nanoTime.getAsLong();
            long remaining = deadline - now;
            if (remaining < 0) {
                // the thread may have resumed after the deadline: a fresh snapshot, of which only the spans
                // exported by the deadline count
                List<SpanData> latest = finishedSpans();
                List<SpanData> onTime = latest.stream().filter(span -> arrivals.arrivedBy(span, deadline)).toList();
                if (onTime.size() >= count) {
                    return latest;
                }
                throw timedOut(count, timeout, onTime);
            }
            // every span of the snapshot was exported before the clock read, so by the deadline: recorded as such
            // for the spans of an exporter that is not tracked
            arrivals.recordIfAbsent(spans, now);
            if (spans.size() >= count) {
                return spans;
            }
            park.accept(Math.min(POLL_NANOS, remaining));
            if (Thread.interrupted()) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting for " + count + " spans");
            }
        }
    }

    private static AssertionError timedOut(int count, Duration timeout, List<SpanData> spans) {
        return new AssertionError("Expected at least " + count + " finished spans within " + timeout
            + " but got " + spans.size() + ": " + names(spans));
    }

    /**
     * @param name the span name
     * @return the finished spans with the given name
     */
    @NonNull
    public List<SpanData> spansNamed(@NonNull String name) {
        return finishedSpans().stream().filter(span -> span.getName().equals(name)).toList();
    }

    /**
     * @param name the span name
     * @return the only finished span with the given name
     * @throws AssertionError if there is not exactly one
     */
    @NonNull
    public SpanData spanNamed(@NonNull String name) {
        List<SpanData> spans = spansNamed(name);
        if (spans.size() != 1) {
            throw new AssertionError("Expected exactly one span named '" + name + "' but found " + spans.size()
                + " among " + names(finishedSpans()));
        }
        return spans.get(0);
    }

    /**
     * @param kind the span kind
     * @return the finished spans of the given kind
     */
    @NonNull
    public List<SpanData> spansOfKind(@NonNull SpanKind kind) {
        return finishedSpans().stream().filter(span -> span.getKind() == kind).toList();
    }

    /**
     * @param parent the parent span
     * @return the finished spans whose parent is {@code parent}
     */
    @NonNull
    public List<SpanData> childrenOf(@NonNull SpanData parent) {
        return finishedSpans().stream()
            .filter(span -> span.getTraceId().equals(parent.getTraceId())
                && span.getParentSpanId().equals(parent.getSpanId()))
            .toList();
    }

    /**
     * @param span a span
     * @return the finished parent of {@code span}, if it has one
     */
    @NonNull
    public Optional<SpanData> parentOf(@NonNull SpanData span) {
        if (!span.getParentSpanContext().isValid()) {
            return Optional.empty();
        }
        return finishedSpans().stream()
            .filter(candidate -> candidate.getTraceId().equals(span.getTraceId())
                && candidate.getSpanId().equals(span.getParentSpanId()))
            .findFirst();
    }

    /**
     * Groups the finished spans by trace. Traces are ordered by their earliest span start, and the spans of each
     * trace by start time, which is the order {@link TracesAssert#hasTracesSatisfyingExactly} expects.
     *
     * @return the finished spans grouped by trace
     */
    @NonNull
    public List<List<SpanData>> traces() {
        Comparator<SpanData> byStart = Comparator.comparingLong(SpanData::getStartEpochNanos);
        Map<String, List<SpanData>> byTrace = new LinkedHashMap<>();
        finishedSpans().stream()
            .sorted(byStart)
            .forEach(span -> byTrace.computeIfAbsent(span.getTraceId(), ignored -> new ArrayList<>()).add(span));
        return List.copyOf(byTrace.values());
    }

    /**
     * @return OpenTelemetry's AssertJ assertions over {@link #traces()}
     */
    @NonNull
    public TracesAssert assertTraces() {
        return TracesAssert.assertThat(traces());
    }

    private static List<String> names(List<SpanData> spans) {
        return spans.stream().map(SpanData::getName).toList();
    }
}
