package io.micronaut.tracing.opentelemetry.startup

import io.micronaut.context.ApplicationContext
import io.micronaut.context.BeanContext
import io.micronaut.context.BeanProvider
import io.micronaut.context.BeanResolutionTracer
import io.micronaut.context.annotation.Context
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Prototype
import io.micronaut.context.annotation.Requires
import io.micronaut.context.exceptions.BeanInstantiationException
import io.micronaut.core.type.Argument
import io.micronaut.inject.BeanDefinition
import io.micronaut.tracing.startup.StartupTracePrototypeBean
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.SpanProcessor
import io.opentelemetry.sdk.trace.data.EventData
import io.opentelemetry.sdk.trace.data.SpanData
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import jakarta.inject.Singleton
import spock.lang.AutoCleanup
import spock.lang.Specification

import java.lang.ref.WeakReference

class StartupTraceSpec extends Specification {

    static final String SPEC_NAME = 'StartupTraceSpec'
    static final String FAILING_SPEC_NAME = 'StartupTraceSpecFailing'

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
        failing.parentSpanId == span(spans, StartupService).spanId

        and: 'the exception event is at the time of the failure, within the span'
        EventData exception = failing.events.find { it.name == 'exception' }
        exception != null
        exception.epochNanos >= failing.startEpochNanos
        exception.epochNanos <= failing.endEpochNanos
        exception.attributes.get(AttributeKey.stringKey('exception.type'))
        exception.attributes.get(AttributeKey.stringKey('exception.stacktrace')).contains('cannot create')
    }

    void 'the recording is drained once taken and nothing is recorded after the startup'() {
        given:
        StartupTraceRecorder recorder = new StartupTraceRecorder()

        when:
        context = ApplicationContext.builder(properties())
            .beanResolutionTracerDiscovery(false)
            .beanResolutionTracer(recorder)
            .start()

        then:
        context.getBean(InMemorySpanExporter).finishedSpanItems.any { it.name == 'micronaut.startup' }
        recorder.creations.isEmpty()

        when: 'a bean is created after the startup'
        context.createBean(PrototypeBean)

        then:
        recorder.creations.isEmpty()
    }

    void 'nothing is recorded in the dev environment when OpenTelemetry is disabled'() {
        given:
        StartupTraceRecorder recorder = new StartupTraceRecorder()

        when:
        context = ApplicationContext.builder(properties() + ['micronaut.otel.enabled': false])
            .environments('dev')
            .beanResolutionTracerDiscovery(false)
            .beanResolutionTracer(recorder)
            .start()

        then:
        !context.containsBean(StartupTraceEmitter)
        recorder.finished

        when: 'a bean is created after the startup'
        context.createBean(StartupTracePrototypeBean)

        then:
        recorder.creations.isEmpty()
        !StartupTraceRecorder.isRecording(context)
    }

    void 'the OpenTelemetry enabled value is compared as the OpenTelemetry beans compare it'() {
        given: 'a value that does not disable the OpenTelemetry beans'
        StartupTraceRecorder recorder = new StartupTraceRecorder()

        when:
        context = ApplicationContext.builder(properties() + ['micronaut.otel.enabled': 'FALSE'])
            .environments('dev')
            .beanResolutionTracerDiscovery(false)
            .beanResolutionTracer(recorder)
            .start()

        then:
        context.containsBean(StartupTraceEmitter)
        context.getBean(InMemorySpanExporter).finishedSpanItems.any { it.name == 'micronaut.startup' }
    }

    void 'the startup trace is emitted when a configurer looks the event listeners up before any bean is created'() {
        given:
        int lookups = ListenerLookupConfigurer.lookups

        when:
        context = ApplicationContext.builder(properties() + [(ListenerLookupConfigurer.PROPERTY): true])
            .beanResolutionTracerDiscovery(true)
            .start()

        then:
        ListenerLookupConfigurer.lookups == lookups + 1
        context.getBean(InMemorySpanExporter).finishedSpanItems.any { it.name == 'micronaut.startup' }
        !StartupTraceRecorder.isRecording(context)
    }

    void 'a recorder registered with the context builder is emitted when a configurer looks the event listeners up before any bean is created'() {
        given: 'neither the dev environment nor the discovery activates the startup trace'
        StartupTraceRecorder recorder = new StartupTraceRecorder()
        int lookups = ListenerLookupConfigurer.lookups

        when:
        context = ApplicationContext.builder(properties() + [(ListenerLookupConfigurer.PROPERTY): true])
            .beanResolutionTracerDiscovery(false)
            .beanResolutionTracer(recorder)
            .start()

        then:
        ListenerLookupConfigurer.lookups == lookups + 1
        context.getBean(InMemorySpanExporter).finishedSpanItems.any { it.name == 'micronaut.startup' }
        recorder.finished
        !StartupTraceRecorder.isRecording(context)

        when: 'a bean is created after the startup'
        context.createBean(StartupTracePrototypeBean)

        then: 'recording stopped'
        recorder.creations.isEmpty()
    }

    void 'a context with startup tracing does not enable it for a later context'() {
        given:
        ApplicationContext enabled = start(true)

        when:
        context = start(false)

        then:
        enabled.getBean(InMemorySpanExporter).finishedSpanItems.any { it.name == 'micronaut.startup' }
        !context.containsBean(StartupTraceEmitter)

        cleanup:
        enabled?.close()
    }

    void 'a context whose start failed is not retained by its recorder'() {
        when:
        WeakReference<ApplicationContext> failed = failedStart()
        for (int i = 0; i < 50 && failed.get() != null; i++) {
            System.gc()
            Thread.sleep(50)
        }

        then:
        failed.get() == null
    }

    void 'a creation that completes after the recording was taken ends with the recording'() {
        given:
        StartupTraceRecorder recorder = new StartupTraceRecorder()
        BeanResolutionTracer.Resolution resolution = resolution()
        BeanDefinition<?> definition = Stub(BeanDefinition) { getBeanType() >> PrototypeBean }
        recorder.traceBeanCreation(resolution, definition, Argument.of(PrototypeBean))

        when:
        StartupTraceRecorder.Recording recording = recorder.finish()
        Thread.sleep(5)
        // a completion that raced the end of the recording, then the callback of the completion
        recording.creations()[0].creation().end(System.nanoTime(), StartupTraceRecorder.Failure.of(new IllegalStateException('after startup')))
        recorder.traceBeanCreationFailed(resolution, definition, new IllegalStateException('after startup'))
        List<SpanData> spans = emitted(recorder, recording)

        then:
        SpanData root = spans.find { it.name == 'micronaut.startup' }
        SpanData creation = span(spans, PrototypeBean)
        creation.endEpochNanos == root.endEpochNanos
        creation.status.statusCode != StatusCode.ERROR
        creation.events.isEmpty()
    }

    void 'the callbacks after the recording was taken do not track the creations'() {
        given:
        StartupTraceRecorder recorder = new StartupTraceRecorder()
        BeanResolutionTracer.Resolution resolution = resolution()
        BeanDefinition<?> definition = Stub(BeanDefinition) { getBeanType() >> PrototypeBean }
        // two nested creations in progress when the recording is taken
        recorder.traceBeanCreation(resolution, definition, Argument.of(PrototypeBean))
        recorder.traceBeanCreation(resolution, definition, Argument.of(PrototypeBean))
        recorder.finish()

        when: 'a bean is created after the recording was taken, within the ones in creation before'
        recorder.traceBeanCreation(resolution, definition, Argument.of(PrototypeBean))

        then: 'it is not tracked'
        recorder.inCreation.get().size() == 2

        when: 'it completes'
        recorder.traceBeanCreated(resolution, definition)

        then: 'the creations still in progress are released too'
        recorder.inCreation.get().isEmpty()
        recorder.creations.isEmpty()

        when: 'the creations in progress complete'
        recorder.traceBeanCreated(resolution, definition)
        recorder.traceBeanCreated(resolution, definition)

        then:
        recorder.inCreation.get().isEmpty()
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

    private static WeakReference<ApplicationContext> failedStart() {
        ApplicationContext failed = ApplicationContext.builder(['spec.name': FAILING_SPEC_NAME, 'otel.register.global': false])
            .beanResolutionTracerDiscovery(true)
            .build()
        try {
            failed.start()
            throw new IllegalStateException('the start should fail')
        } catch (BeanInstantiationException ignored) {
            // the eager bean fails the start
        }
        assert StartupTraceRecorder.isRecording(failed)
        new WeakReference<>(failed)
    }

    private BeanResolutionTracer.Resolution resolution() {
        BeanContext beanContext = Stub(BeanContext)
        Stub(BeanResolutionTracer.Resolution) { getBeanContext() >> beanContext }
    }

    private List<SpanData> emitted(StartupTraceRecorder recorder, StartupTraceRecorder.Recording recording) {
        InMemorySpanExporter exporter = InMemorySpanExporter.create()
        SdkTracerProvider provider = SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(exporter))
            .build()
        String name = StartupTraceEmitter.INSTRUMENTATION_NAME
        StartupTraceEmitter.emit(provider.get(name), recorder, recording)
        List<SpanData> spans = exporter.finishedSpanItems
        provider.close()
        spans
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
    @Prototype
    static class PrototypeBean {
    }

    @Requires(property = 'spec.name', value = FAILING_SPEC_NAME)
    @Context
    static class FailingEagerBean {
        FailingEagerBean() {
            throw new IllegalStateException('cannot start')
        }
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
