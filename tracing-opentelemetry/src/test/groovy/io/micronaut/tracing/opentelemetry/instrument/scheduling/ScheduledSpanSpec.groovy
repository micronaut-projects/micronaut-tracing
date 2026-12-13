package io.micronaut.tracing.opentelemetry.instrument.scheduling

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Requires
import io.micronaut.scheduling.annotation.Scheduled
import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.SpanId
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.api.trace.Tracer
import io.opentelemetry.context.Scope
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SpanProcessor
import io.opentelemetry.sdk.trace.data.SpanData
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import io.opentelemetry.semconv.CodeAttributes
import io.opentelemetry.semconv.ExceptionAttributes
import jakarta.inject.Singleton
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ScheduledSpanSpec extends Specification {

    @AutoCleanup
    ApplicationContext context

    InMemorySpanExporter exporter

    Map<String, Object> configuration() {
        [
            'spec.name'           : 'ScheduledSpanSpec',
            'otel.register.global': false
        ]
    }

    protected void start(Map<String, Object> properties = [:]) {
        context = ApplicationContext.run(configuration() + properties)
        exporter = context.getBean(InMemorySpanExporter)
    }

    private List<SpanData> spansNamed(String name) {
        exporter.finishedSpanItems.findAll { it.name == name }
    }

    private List<SpanData> groovySpans() {
        // the span name of a nested class starts with the name of its enclosing class
        exporter.finishedSpanItems.findAll { it.name.endsWith('GroovyJob.run') }
    }

    void 'each run of a Java scheduled method is the root span of a new trace'() {
        given:
        start()
        def job = context.getBean(ScheduledJavaJob)

        expect:
        new PollingConditions(timeout: 10).eventually {
            assert spansNamed('ScheduledJavaJob.tick').size() >= 3
        }

        when:
        def spans = spansNamed('ScheduledJavaJob.tick')

        then:
        spans.every { !it.parentSpanContext.valid }
        spans.every { it.kind == SpanKind.INTERNAL }
        spans.every { it.status.statusCode == StatusCode.UNSET }
        spans.every { it.attributes.get(CodeAttributes.CODE_FUNCTION_NAME) == ScheduledJavaJob.name + '.tick' }
        spans.every { it.attributes.get(ScheduledSpanInterceptor.FIXED_DELAY) == '50ms' }
        spans.every { it.attributes.get(ScheduledSpanInterceptor.CRON) == null }
        spans.every { it.instrumentationScopeInfo.name == 'io.micronaut.scheduling' }
        spans*.traceId.toSet().size() == spans.size()
        // the run span is current while the method runs
        job.traceIds.containsAll(spans*.traceId)
        job.spanIds.containsAll(spans*.spanId)
    }

    void 'a failed run records the exception and has the error status'() {
        given:
        start()

        expect:
        new PollingConditions(timeout: 10).eventually {
            assert spansNamed('ScheduledJavaJob.fail').size() >= 2
        }

        when:
        def spans = spansNamed('ScheduledJavaJob.fail')

        then:
        spans.every { !it.parentSpanContext.valid }
        spans.every { it.status.statusCode == StatusCode.ERROR }
        spans.every { it.attributes.get(ScheduledSpanInterceptor.FIXED_RATE) == '50ms' }
        spans.every { span ->
            span.events.any {
                it.name == 'exception' && it.attributes.get(ExceptionAttributes.EXCEPTION_MESSAGE) == 'boom'
            }
        }
    }

    void 'the run of an asynchronous scheduled method ends when its stage completes'() {
        given:
        start()

        expect:
        new PollingConditions(timeout: 10).eventually {
            assert spansNamed('AsyncScheduledJavaJob.run').size() == 1
        }

        when:
        def span = spansNamed('AsyncScheduledJavaJob.run')[0]

        then: 'the late failure of the stage is recorded, not a successful dispatch'
        span.status.statusCode == StatusCode.ERROR
        span.events.any {
            it.name == 'exception' && it.attributes.get(ExceptionAttributes.EXCEPTION_MESSAGE) == 'late failure'
        }
        span.endEpochNanos - span.startEpochNanos >= TimeUnit.MILLISECONDS.toNanos(AsyncScheduledJavaJob.DELAY_MILLIS)
    }

    void 'the run of an asynchronous void scheduled method is traced where it runs, until it fails'() {
        given:
        start()
        def job = context.getBean(AsyncVoidScheduledJavaJob)

        expect:
        new PollingConditions(timeout: 10).eventually {
            assert spansNamed('AsyncVoidScheduledJavaJob.run').size() == 1
        }

        when:
        def span = spansNamed('AsyncVoidScheduledJavaJob.run')[0]

        then: 'the failure after the dispatch is recorded on the span, which is current while the method runs'
        !span.parentSpanContext.valid
        span.status.statusCode == StatusCode.ERROR
        span.events.any {
            it.name == 'exception' && it.attributes.get(ExceptionAttributes.EXCEPTION_MESSAGE) == 'late void failure'
        }
        span.endEpochNanos - span.startEpochNanos >= TimeUnit.MILLISECONDS.toNanos(AsyncVoidScheduledJavaJob.DELAY_MILLIS)
        job.spanId == span.spanContext.spanId
    }

    void 'the run of an asynchronous void scheduled method ends where it runs on an executor that does not propagate the context'() {
        given:
        start(
            'spec.non-propagating-executor': true,
            ("micronaut.executors.${NonPropagatingAsyncVoidScheduledJavaJob.EXECUTOR}.type".toString()): 'fixed',
            ("micronaut.executors.${NonPropagatingAsyncVoidScheduledJavaJob.EXECUTOR}.propagate-context".toString()): false
        )
        def job = context.getBean(NonPropagatingAsyncVoidScheduledJavaJob)

        expect:
        new PollingConditions(timeout: 10).eventually {
            assert spansNamed('NonPropagatingAsyncVoidScheduledJavaJob.run').size() == 1
        }

        when:
        def span = spansNamed('NonPropagatingAsyncVoidScheduledJavaJob.run')[0]

        then: 'the failure is recorded on the one span of the run, which is current while the method runs'
        span.status.statusCode == StatusCode.ERROR
        span.events.findAll { it.name == 'exception' }*.attributes*.get(ExceptionAttributes.EXCEPTION_MESSAGE) ==
            ['void failure without propagation']
        job.spanId == span.spanContext.spanId
    }

    void 'the @NewSpan span of an asynchronous scheduled method is a child of its run, which ends after the work'() {
        given:
        start()
        def job = context.getBean(AsyncNewSpanScheduledJavaJob)

        expect:
        new PollingConditions(timeout: 10).eventually {
            assert spansNamed('AsyncNewSpanScheduledJavaJob.run').size() == 1
            assert exporter.finishedSpanItems.any { it.name.endsWith('async-work') }
        }

        when:
        def run = spansNamed('AsyncNewSpanScheduledJavaJob.run')[0]
        def work = exporter.finishedSpanItems.find { it.name.endsWith('async-work') }

        then: 'one trace: the run is the root and the parent of the @NewSpan span'
        !run.parentSpanContext.valid
        work.traceId == run.traceId
        work.parentSpanId == run.spanId
        exporter.finishedSpanItems.count { it.traceId != run.traceId && it.name.endsWith('async-work') } == 0

        and: 'the run lasts until the method finished on the thread of the executor'
        run.endEpochNanos - run.startEpochNanos >= TimeUnit.MILLISECONDS.toNanos(AsyncNewSpanScheduledJavaJob.DELAY_MILLIS)
        run.endEpochNanos >= work.endEpochNanos
        job.spanId == work.spanContext.spanId
    }

    void 'each run of a Groovy scheduled method is traced, with its cron'() {
        given:
        start()

        expect:
        new PollingConditions(timeout: 10).eventually {
            assert groovySpans().size() >= 1
        }
        def span = groovySpans()[0]
        !span.parentSpanContext.valid
        span.attributes.get(CodeAttributes.CODE_FUNCTION_NAME) == GroovyJob.name + '.run'
        span.attributes.get(ScheduledSpanInterceptor.CRON) == '* * * * * *'
    }

    void 'a direct call of a scheduled method is not traced'() {
        given:
        start()
        def job = context.getBean(ScheduledJavaJob)
        Span parent = context.getBean(Tracer).spanBuilder('parent').startSpan()

        when:
        Scope scope = parent.makeCurrent()
        try {
            job.tick()
        } finally {
            scope.close()
            parent.end()
        }

        then:
        new PollingConditions(timeout: 10).eventually {
            assert spansNamed('parent').size() == 1
        }
        exporter.finishedSpanItems.every { it.parentSpanId != parent.spanContext.spanId }

        and: 'the method ran in the trace of the caller, not in a new trace'
        job.traceIds.contains(parent.spanContext.traceId)
    }

    void 'the scheduled method of a final class runs untraced'() {
        given:
        start()
        def job = context.getBean(FinalScheduledJavaJob)

        expect:
        new PollingConditions(timeout: 10).eventually {
            assert job.ticks.get() >= 3
            assert spansNamed('ScheduledJavaJob.tick').size() >= 1
        }
        spansNamed('FinalScheduledJavaJob.tick').isEmpty()
    }

    void 'the scheduled methods are not traced when disabled with #value'() {
        given:
        start('tracing.opentelemetry.scheduled.enabled': value)
        def job = context.getBean(ScheduledJavaJob)

        expect:
        !context.findBean(ScheduledSpanInterceptor).present
        new PollingConditions(timeout: 10).eventually {
            assert job.ticks.get() >= 3
            assert job.failures.get() >= 2
        }
        !context.getBean(OpenTelemetryScheduledConfig).enabled
        // only the @NewSpan spans of AsyncNewSpanScheduledJavaJob remain
        exporter.finishedSpanItems.every { it.instrumentationScopeInfo.name != 'io.micronaut.scheduling' }

        where: 'the string values come from a string property source, as an environment variable does'
        value << [false, 'false', 'FALSE']
    }

    void 'a nested invocation of a scheduled method within its run does not start another span'() {
        given:
        start()
        def job = context.getBean(ReentrantScheduledJavaJob)

        expect:
        context.getBean(OpenTelemetryScheduledConfig).enabled
        new PollingConditions(timeout: 10).eventually {
            assert job.runs.get() >= 2
        }

        when:
        def spans = spansNamed('ReentrantScheduledJavaJob.run')

        then: 'the nested call of the same method and the call of another scheduled method run in the span of the run'
        job.runSpanIds.containsAll(job.nestedSpanIds)
        job.runSpanIds.containsAll(job.otherSpanIds)
        !job.otherSpanIds.isEmpty()
        !job.nestedSpanIds.isEmpty()
        !job.runSpanIds.contains(SpanId.invalid)
        // the nested calls did not start spans of their own
        !spans.isEmpty()
        job.runSpanIds.containsAll(spans*.spanId)
        spansNamed('ReentrantScheduledJavaJob.other').isEmpty()
    }

    @Requires(property = 'spec.name', value = 'ScheduledSpanSpec')
    @Factory
    static class ExporterFactory {

        @Singleton
        InMemorySpanExporter exporter() {
            InMemorySpanExporter.create()
        }

        @Singleton
        SpanProcessor processor(InMemorySpanExporter exporter) {
            SimpleSpanProcessor.create(exporter)
        }
    }

    @Requires(property = 'spec.name', value = 'ScheduledSpanSpec')
    @Singleton
    static class GroovyJob {

        final AtomicInteger runs = new AtomicInteger()

        @Scheduled(cron = '* * * * * *')
        void run() {
            runs.incrementAndGet()
        }
    }
}
