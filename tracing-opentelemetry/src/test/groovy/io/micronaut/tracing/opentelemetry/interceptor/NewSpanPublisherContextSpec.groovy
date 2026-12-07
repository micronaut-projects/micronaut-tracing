package io.micronaut.tracing.opentelemetry.interceptor

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Requires
import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.tracing.annotation.NewSpan
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext
import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.Tracer
import io.opentelemetry.context.Context
import io.opentelemetry.context.Scope
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SpanProcessor
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import jakarta.inject.Singleton
import org.reactivestreams.Subscription
import reactor.core.publisher.BaseSubscriber
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import reactor.core.publisher.SignalType
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.util.concurrent.CopyOnWriteArrayList

/**
 * The publisher of a reactive {@code @NewSpan} method keeps its Reactor semantics, receives the demand of its
 * subscriber in the context of the span, and emits in the context of the caller.
 */
class NewSpanPublisherContextSpec extends Specification {

    @Shared
    @AutoCleanup
    ApplicationContext context = ApplicationContext.run([
        'spec.name'           : 'NewSpanPublisherContextSpec',
        'otel.register.global': false
    ])

    InMemorySpanExporter exporter = context.getBean(InMemorySpanExporter)
    ReactiveService service = context.getBean(ReactiveService)

    void cleanup() {
        exporter.reset()
    }

    void 'a successful Mono completes, it is not cancelled after its value'() {
        when:
        String value = service.mono().block()

        then:
        value == 'value'
        service.signals == [SignalType.ON_COMPLETE]
        exporter.finishedSpanItems.size() == 1
    }

    void 'the demand of a subscriber requesting after subscribe runs in the context of the span'() {
        given:
        def subscriber = new BaseSubscriber<Integer>() {
            @Override
            protected void hookOnSubscribe(Subscription subscription) {
                // no request on subscription
            }
        }

        when:
        service.flux().subscribe(subscriber)
        subscriber.request(1)
        subscriber.request(2)
        subscriber.dispose()

        then:
        service.requestSpans.size() == 2
        service.requestSpans.every { it.valid }
        exporter.finishedSpanItems.size() == 1
        service.requestSpans.every { it.spanId == exporter.finishedSpanItems[0].spanId }
    }

    void 'the signals of a demand requested after subscribe are not emitted in the span of the method'() {
        given:
        List<Span> downstream = new CopyOnWriteArrayList<>()
        def subscriber = new BaseSubscriber<Integer>() {
            @Override
            protected void hookOnSubscribe(Subscription subscription) {
                // no request on subscription
            }

            @Override
            protected void hookOnNext(Integer value) {
                downstream << Span.current()
            }
        }

        when:
        service.flux().subscribe(subscriber)
        subscriber.request(1)
        subscriber.request(2)
        subscriber.dispose()

        then: 'the demand runs in the span of the method, the signals in the context of the caller'
        service.requestSpans.every { it.spanId == exporter.finishedSpanItems[0].spanId }
        downstream.size() == 3
        downstream.every { !it.spanContext.valid }
    }

    void 'the operators of the caller see the child span it made current within a propagated request span'() {
        given:
        Tracer tracer = context.getBean(Tracer)
        Span request = tracer.spanBuilder('request').startSpan()
        Context requestContext = Context.root().with(request)
        Span seen = null
        Span child = null

        when: 'the propagated context holds the request span and the caller makes a child current without propagating it'
        PropagatedContext.getOrEmpty().plus(new OpenTelemetryPropagationContext(requestContext)).propagate {
            child = tracer.spanBuilder('child').setParent(requestContext).startSpan()
            try (Scope ignored = child.makeCurrent()) {
                seen = service.mono().map { Span.current() }.block()
            } finally {
                child.end()
            }
        }
        request.end()

        then:
        seen.spanContext.spanId == child.spanContext.spanId
        exporter.finishedSpanItems.find { it.name.endsWith('mono') }.parentSpanId == child.spanContext.spanId
    }

    void 'a root @NewSpan call does not leave its span current for the operators of the caller'() {
        when: 'called outside of any trace, e.g. outside of an HTTP request'
        Span seen = service.mono().map { Span.current() }.block()

        then:
        !seen.spanContext.valid
    }

    @Requires(property = 'spec.name', value = 'NewSpanPublisherContextSpec')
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

    @Requires(property = 'spec.name', value = 'NewSpanPublisherContextSpec')
    @Singleton
    static class ReactiveService {

        final List<SignalType> signals = new CopyOnWriteArrayList<>()
        final List<io.opentelemetry.api.trace.SpanContext> requestSpans = new CopyOnWriteArrayList<>()

        @NewSpan('mono')
        Mono<String> mono() {
            signals.clear()
            Mono.just('value').doFinally { signals.add(it) }
        }

        @NewSpan('flux')
        Flux<Integer> flux() {
            requestSpans.clear()
            Flux.range(1, 10).doOnRequest { requestSpans.add(Span.current().spanContext) }
        }
    }
}
