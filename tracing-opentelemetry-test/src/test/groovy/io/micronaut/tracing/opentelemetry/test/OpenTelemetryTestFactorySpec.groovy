package io.micronaut.tracing.opentelemetry.test

import io.micronaut.context.ApplicationContext
import io.opentelemetry.sdk.trace.data.SpanData
import java.util.function.LongSupplier
import java.util.concurrent.CopyOnWriteArrayList
import jakarta.inject.Singleton
import io.opentelemetry.sdk.trace.SpanProcessor
import io.opentelemetry.sdk.trace.ReadableSpan
import io.opentelemetry.sdk.trace.ReadWriteSpan
import io.opentelemetry.context.Context
import io.micronaut.context.annotation.Requires
import java.util.function.LongConsumer
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.TimeUnit
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.micronaut.tracing.opentelemetry.OpenTelemetryBuilderCustomizer
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.api.trace.Tracer
import io.opentelemetry.context.Scope
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.testing.assertj.SpanDataAssert
import io.opentelemetry.sdk.testing.assertj.TraceAssert
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import spock.lang.AutoCleanup
import spock.lang.Specification

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer

import static io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.assertThat

class OpenTelemetryTestFactorySpec extends Specification {

    @AutoCleanup
    ApplicationContext context

    void "spans are exported synchronously to the in-memory exporter"() {
        given:
        context = ApplicationContext.run()
        TestSpans spans = context.getBean(TestSpans)
        Tracer tracer = context.getBean(OpenTelemetry).getTracer("test")

        when:
        def parent = tracer.spanBuilder("parent").setSpanKind(SpanKind.SERVER).startSpan()
        try (Scope ignored = parent.makeCurrent()) {
            tracer.spanBuilder("child").setSpanKind(SpanKind.CLIENT).startSpan().end()
        }
        parent.end()

        then:
        spans.finishedSpans()*.name == ["child", "parent"]
        spans.exporter().is(context.getBean(InMemorySpanExporter))
        spans.spanNamed("parent").kind == SpanKind.SERVER
        spans.spansOfKind(SpanKind.CLIENT)*.name == ["child"]
        spans.childrenOf(spans.spanNamed("parent"))*.name == ["child"]
        spans.parentOf(spans.spanNamed("child")).get().name == "parent"
        !spans.parentOf(spans.spanNamed("parent")).present
        spans.traces().size() == 1
        spans.traces()[0]*.name == ["parent", "child"]

        and:
        // Groovy closures must be coerced to Consumer, otherwise the Iterable overload is chosen
        spans.assertTraces().hasTracesSatisfyingExactly({ TraceAssert trace ->
            trace.hasSpansSatisfyingExactly(
                { SpanDataAssert span -> span.hasName("parent").hasNoParent() } as Consumer<SpanDataAssert>,
                { SpanDataAssert span -> span.hasName("child").hasParent(spans.spanNamed("parent")) } as Consumer<SpanDataAssert>
            )
        } as Consumer<TraceAssert>)
        assertThat(spans.spanNamed("child")).hasKind(SpanKind.CLIENT)

        when:
        spans.reset()

        then:
        spans.finishedSpans().empty
    }

    void "awaitSpans waits for spans ended on another thread"() {
        given:
        context = ApplicationContext.run()
        TestSpans spans = context.getBean(TestSpans)
        Tracer tracer = context.getBean(OpenTelemetry).getTracer("test")

        when:
        CompletableFuture.runAsync {
            Thread.sleep(100)
            tracer.spanBuilder("async").startSpan().end()
        }

        then:
        spans.awaitSpans(1)*.name == ["async"]

        when:
        spans.awaitSpans(2, Duration.ofMillis(50))

        then:
        AssertionError e = thrown()
        e.message.contains("Expected at least 2 finished spans")
        e.message.contains("async")
    }

    void "awaitSpans accepts a span exported before the timeout when the waiting thread resumes after it"() {
        given: 'a span is exported at 2 ms of an 8 ms wait, and the waiting thread resumes at 9 ms'
        AtomicLong clock = new AtomicLong()
        InMemorySpanExporter exporter = InMemorySpanExporter.create()
        SpanArrivals arrivals = new SpanArrivals(clock::get)
        Tracer tracer = tracer(exporter, arrivals)
        TestSpans spans = new TestSpans(exporter, arrivals, clock::get, { long nanos ->
            clock.set(ms(2))
            tracer.spanBuilder("on-time").startSpan().end()
            clock.set(ms(9))
        } as LongConsumer)

        expect:
        spans.awaitSpans(1, Duration.ofMillis(8))*.name == ["on-time"]
    }

    void "awaitSpans does not accept a span exported after the timeout"() {
        given: 'a span is exported at 5 ms of a 1 ms wait'
        AtomicLong clock = new AtomicLong()
        InMemorySpanExporter exporter = InMemorySpanExporter.create()
        SpanArrivals arrivals = new SpanArrivals(clock::get)
        Tracer tracer = tracer(exporter, arrivals)
        List<Long> parks = []
        TestSpans spans = new TestSpans(exporter, arrivals, clock::get, { long nanos ->
            parks << nanos
            clock.set(ms(5))
            tracer.spanBuilder("late").startSpan().end()
        } as LongConsumer)

        when:
        spans.awaitSpans(1, Duration.ofMillis(1))

        then: 'the wait was capped at the timeout, and the late span does not count'
        AssertionError e = thrown()
        parks == [ms(1)]
        e.message.contains("but got 0")
    }

    void "awaitSpans takes a fresh snapshot once the deadline has passed"() {
        given: 'the first snapshot is empty, a span is exported at 7.5 ms, and the clock then reads 9 ms'
        AtomicLong exportClock = new AtomicLong()
        InMemorySpanExporter exporter = InMemorySpanExporter.create()
        SpanArrivals arrivals = new SpanArrivals(exportClock::get)
        Tracer tracer = tracer(exporter, arrivals)
        int reads = 0
        LongSupplier clock = {
            if (++reads == 2) {
                exportClock.set(TimeUnit.MICROSECONDS.toNanos(7500))
                tracer.spanBuilder("on-time").startSpan().end()
                return ms(9)
            }
            return 0L
        } as LongSupplier
        TestSpans spans = new TestSpans(exporter, arrivals, clock, { throw new IllegalStateException("no wait expected") } as LongConsumer)

        expect:
        spans.awaitSpans(1, Duration.ofMillis(8))*.name == ["on-time"]
    }

    void "a TestSpans created for an exporter counts the spans it already holds"() {
        given:
        InMemorySpanExporter exporter = InMemorySpanExporter.create()
        SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()
            .get("test").spanBuilder("exported").startSpan().end()

        expect:
        new TestSpans(exporter).awaitSpans(1, Duration.ZERO)*.name == ["exported"]
    }

    void "a span of an untracked exporter exported once the wait has started is not counted after the deadline"() {
        given: 'the span is exported while the clock starts, after the snapshot of the spans already exported'
        InMemorySpanExporter exporter = InMemorySpanExporter.create()
        Tracer tracer = SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(exporter)).build().get("test")
        int reads = 0
        LongSupplier clock = {
            if (++reads == 1) {
                tracer.spanBuilder("late").startSpan().end()
                return 0L
            }
            return ms(5)
        } as LongSupplier
        TestSpans spans = new TestSpans(exporter, new SpanArrivals(), clock, { } as LongConsumer)

        when:
        spans.awaitSpans(1, Duration.ofMillis(1))

        then:
        AssertionError e = thrown()
        e.message.contains("but got 0")
    }

    void "the timeout of an untracked exporter reports the spans found before the deadline"() {
        given: 'one of the two spans is exported during the first wait, and the clock then passes the deadline'
        InMemorySpanExporter exporter = InMemorySpanExporter.create()
        Tracer tracer = SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(exporter)).build().get("test")
        AtomicLong clock = new AtomicLong()
        TestSpans spans = new TestSpans(exporter, new SpanArrivals(), clock::get, { long nanos ->
            if (clock.get() == 0L) {
                tracer.spanBuilder("first").startSpan().end()
                clock.set(ms(1))
            } else {
                clock.set(ms(5))
            }
        } as LongConsumer)

        when:
        spans.awaitSpans(2, Duration.ofMillis(2))

        then:
        AssertionError e = thrown()
        e.message.contains("but got 1: [first]")
    }

    void "a poll that sees a span before its processor callback keeps the earlier arrival"() {
        given: 'a span is in the exporter, a poll records it at 1 ms, and the processor callback comes at 5 ms'
        InMemorySpanExporter exporter = InMemorySpanExporter.create()
        SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()
            .get("test").spanBuilder("polled").startSpan().end()
        SpanData span = exporter.finishedSpanItems[0]
        AtomicLong clock = new AtomicLong(ms(5))
        SpanArrivals arrivals = new SpanArrivals(clock::get)
        arrivals.recordSeen([span], ms(1))

        when:
        arrivals.onEnd(Stub(ReadableSpan) { getSpanContext() >> span.spanContext })

        then:
        arrivals.arrivedBy(span, ms(2))
    }

    void "the span arrival tracker is not a span processor candidate for the application"() {
        given:
        context = ApplicationContext.run(["spec.processor": true])
        TestSpans spans = context.getBean(TestSpans)
        ApplicationSpanProcessor processor = context.getBean(ApplicationSpanProcessor)

        when:
        context.getBean(OpenTelemetry).getTracer("test").spanBuilder("app").startSpan().end()

        then: 'the processor of the application is the one registered, and the span is still tracked'
        processor.ended == ["app"]
        spans.awaitSpans(1, Duration.ZERO)*.name == ["app"]
        !context.getBeansOfType(SpanProcessor).any { it instanceof SpanArrivals }
    }

    void "spanNamed fails when the span is missing"() {
        given:
        context = ApplicationContext.run()

        when:
        context.getBean(TestSpans).spanNamed("missing")

        then:
        AssertionError e = thrown()
        e.message.contains("Expected exactly one span named 'missing' but found 0")
    }

    void "metrics are collected by the in-memory metric reader"() {
        given:
        context = ApplicationContext.run()
        def meter = context.getBean(OpenTelemetry).getMeter("test")

        when:
        meter.counterBuilder("test.counter").build().add(3)

        then:
        context.getBean(InMemoryMetricReader).collectAllMetrics()*.name == ["test.counter"]
    }

    void "the metric reader registration can be disabled"() {
        given:
        context = ApplicationContext.run(["tracing.opentelemetry.test.metrics.enabled": false])
        def meter = context.getBean(OpenTelemetry).getMeter("test")

        when:
        meter.counterBuilder("test.counter").build().add(3)

        then:
        context.getBean(InMemoryMetricReader).collectAllMetrics().empty
        testCustomizers(context).size() == 1
    }

    void "the test support can be disabled"() {
        given:
        context = ApplicationContext.run(["tracing.opentelemetry.test.enabled": false])

        expect:
        !context.containsBean(TestSpans)
        !context.containsBean(InMemorySpanExporter)
        !context.containsBean(InMemoryMetricReader)
        testCustomizers(context).empty
        // the SDK built by DefaultOpenTelemetryFactory, with no test span processor
        context.getBean(OpenTelemetry) instanceof OpenTelemetrySdk
    }

    // other modules register customizers too (e.g. the sampler customizer of tracing-opentelemetry),
    // so only count the ones of the test support
    private static Collection<OpenTelemetryBuilderCustomizer> testCustomizers(ApplicationContext context) {
        context.getBeansOfType(OpenTelemetryBuilderCustomizer).findAll {
            it.getClass().name.startsWith(OpenTelemetryTestFactory.package.name + '.')
        }
    }

    private static Tracer tracer(InMemorySpanExporter exporter, SpanArrivals arrivals) {
        SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(exporter))
            .addSpanProcessor(arrivals)
            .build()
            .get("test")
    }

    private static long ms(long millis) {
        TimeUnit.MILLISECONDS.toNanos(millis)
    }

    @Singleton
    @Requires(property = "spec.processor")
    static class ApplicationSpanProcessor implements SpanProcessor {
        final List<String> ended = new CopyOnWriteArrayList<>()

        @Override
        void onStart(Context parentContext, ReadWriteSpan span) {
        }

        @Override
        boolean isStartRequired() {
            false
        }

        @Override
        void onEnd(ReadableSpan span) {
            ended << span.name
        }

        @Override
        boolean isEndRequired() {
            true
        }
    }
}
