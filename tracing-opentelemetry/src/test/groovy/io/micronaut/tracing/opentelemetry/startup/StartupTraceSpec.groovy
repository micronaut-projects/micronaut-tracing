package io.micronaut.tracing.opentelemetry.startup

import io.micronaut.context.ApplicationContext
import io.micronaut.context.BeanProvider
import io.micronaut.context.annotation.Context
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Requires
import io.micronaut.context.exceptions.BeanInstantiationException
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SpanProcessor
import io.opentelemetry.sdk.trace.data.SpanData
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import jakarta.inject.Singleton
import spock.lang.AutoCleanup
import spock.lang.Specification

class StartupTraceSpec extends Specification {

    static final String SPEC_NAME = 'StartupTraceSpec'

    @AutoCleanup
    ApplicationContext context

    void 'the startup trace has a span per created bean, nested under the bean it was created for'() {
        when:
        context = start(true)
        List<SpanData> spans = context.getBean(InMemorySpanExporter).finishedSpanItems

        then:
        SpanData root = spans.find { it.name == 'micronaut.startup' }
        root != null
        !root.parentSpanContext.valid
        root.attributes.get(StartupTraceEmitter.BEAN_COUNT) > 0
        spans.every { it.traceId == root.traceId }

        and: 'the service is a child of the root span'
        SpanData service = span(spans, StartupService)
        service.parentSpanId == root.spanId
        service.attributes.get(StartupTraceEmitter.BEAN_TYPE) == StartupService.name

        and: 'the repository is created for the constructor of the service'
        SpanData repository = span(spans, StartupRepository)
        repository.parentSpanId == service.spanId
        repository.attributes.get(StartupTraceEmitter.INJECTION_KIND) == 'constructor'
        repository.attributes.get(StartupTraceEmitter.INJECTION_DECLARING_TYPE) == StartupService.name

        and: 'the spans are within the startup'
        repository.startEpochNanos >= service.startEpochNanos
        repository.endEpochNanos <= service.endEpochNanos
        service.startEpochNanos >= root.startEpochNanos
        service.endEpochNanos <= root.endEpochNanos
    }

    void 'a failed bean creation is an error span'() {
        when:
        context = start(true)
        List<SpanData> spans = context.getBean(InMemorySpanExporter).finishedSpanItems

        then:
        SpanData failing = span(spans, FailingBean)
        failing.status.statusCode == StatusCode.ERROR
        failing.events.any { it.name == 'exception' }
        failing.parentSpanId == span(spans, StartupService).spanId
    }

    void 'the dev environment activates the startup trace'() {
        when:
        context = ApplicationContext.builder(properties())
            .environments('dev')
            .beanResolutionTracerDiscovery(false)
            .start()

        then:
        context.getBean(InMemorySpanExporter).finishedSpanItems.any { it.name == 'micronaut.startup' }
    }

    void 'the startup trace is not active by default'() {
        when:
        context = start(false)

        then:
        !context.getBean(InMemorySpanExporter).finishedSpanItems.any { it.name == 'micronaut.startup' }
    }

    private static ApplicationContext start(boolean discovery) {
        ApplicationContext.builder(properties())
            .beanResolutionTracerDiscovery(discovery)
            .start()
    }

    private static Map<String, Object> properties() {
        ['spec.name': SPEC_NAME, 'otel.register.global': false]
    }

    private static SpanData span(List<SpanData> spans, Class<?> type) {
        spans.find { it.attributes.get(StartupTraceEmitter.BEAN_TYPE) == type.name }
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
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

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @Singleton
    static class StartupRepository {
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @Singleton
    static class FailingBean {
        FailingBean() {
            throw new IllegalStateException('cannot create')
        }
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @Context
    static class StartupService {
        StartupService(StartupRepository repository, BeanProvider<FailingBean> failing) {
            try {
                failing.get()
            } catch (BeanInstantiationException ignored) {
                // the failure is traced, the service still starts
            }
        }
    }
}
