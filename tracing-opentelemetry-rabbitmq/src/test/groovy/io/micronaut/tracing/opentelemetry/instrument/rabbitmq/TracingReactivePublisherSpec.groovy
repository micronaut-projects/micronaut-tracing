package io.micronaut.tracing.opentelemetry.instrument.rabbitmq

import com.rabbitmq.client.AMQP
import io.micronaut.context.event.BeanCreatedEvent
import io.micronaut.core.async.propagation.ReactorPropagation
import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.rabbitmq.reactive.RabbitPublishState
import io.micronaut.rabbitmq.reactive.ReactivePublisher
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.baggage.propagation.W3CBaggagePropagator
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator
import io.opentelemetry.context.propagation.ContextPropagators
import io.opentelemetry.context.propagation.TextMapPropagator
import io.opentelemetry.sdk.trace.ReadWriteSpan
import io.opentelemetry.sdk.trace.ReadableSpan
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.trace.SpanProcessor
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.util.concurrent.atomic.AtomicInteger

class TracingReactivePublisherSpec extends Specification {

    void "publish injects trace headers and emits a producer span"() {
        given:
        def exporter = InMemorySpanExporter.create()
        OpenTelemetry openTelemetry = openTelemetry(exporter)
        def telemetry = new RabbitMQTelemetry(openTelemetry)
        def delegate = Mock(ReactivePublisher)
        def publisher = new TracingReactivePublisher(delegate, telemetry)
        def publishState = new RabbitPublishState("orders", "created", false, new AMQP.BasicProperties(), "hello".bytes)

        when:
        Mono.from(publisher.publish(publishState)).block()

        then:
        1 * delegate.publish(_) >> { RabbitPublishState state ->
            assert state.properties.headers.traceparent
            Mono.empty()
        }
        exporter.finishedSpanItems.size() == 1
        exporter.finishedSpanItems[0].kind.name() == "PRODUCER"
        exporter.finishedSpanItems[0].attributes.asMap().values().contains("rabbitmq")
    }

    void "publish does not start a span before subscription"() {
        given:
        def exporter = InMemorySpanExporter.create()
        def spanProcessor = new CountingSpanProcessor()
        def telemetry = new RabbitMQTelemetry(openTelemetry(exporter, spanProcessor))
        def delegate = Mock(ReactivePublisher)
        def publisher = new TracingReactivePublisher(delegate, telemetry)
        def publishState = new RabbitPublishState("orders", "created", false, new AMQP.BasicProperties(), "hello".bytes)

        when:
        def result = publisher.publish(publishState)

        then:
        0 * delegate._
        spanProcessor.started.get() == 0
        spanProcessor.ended.get() == 0
        exporter.finishedSpanItems.empty

        when:
        Mono.from(result).block()

        then:
        1 * delegate.publish(_) >> Mono.empty()
        spanProcessor.started.get() == 1
        spanProcessor.ended.get() == 1
        exporter.finishedSpanItems.size() == 1
    }

    void "publish and confirm emits a producer span"() {
        given:
        def exporter = InMemorySpanExporter.create()
        def telemetry = new RabbitMQTelemetry(openTelemetry(exporter))
        def delegate = Mock(ReactivePublisher)
        def publisher = new TracingReactivePublisher(delegate, telemetry)
        def publishState = new RabbitPublishState("", "created", true, new AMQP.BasicProperties(), "hello".bytes)

        when:
        Mono.from(publisher.publishAndConfirm(publishState)).block()

        then:
        1 * delegate.publishAndConfirm(_) >> Mono.empty()
        exporter.finishedSpanItems.size() == 1
        exporter.finishedSpanItems[0].attributes.asMap().values().contains("created")
    }

    void "publish and reply returns consumer state and emits a producer span"() {
        given:
        def exporter = InMemorySpanExporter.create()
        def telemetry = new RabbitMQTelemetry(openTelemetry(exporter))
        def delegate = Mock(ReactivePublisher)
        def publisher = new TracingReactivePublisher(delegate, telemetry)
        def publishState = new RabbitPublishState("orders", "created", false, new AMQP.BasicProperties.Builder().headers([existing: "value"]).build(), "hello".bytes)
        def replyState = Mock(io.micronaut.rabbitmq.bind.RabbitConsumerState)

        when:
        def result = Mono.from(publisher.publishAndReply(publishState)).block()

        then:
        result.is(replyState)
        1 * delegate.publishAndReply(_) >> { RabbitPublishState state ->
            assert state.properties.headers.existing == "value"
            assert state.properties.headers.traceparent
            Mono.just(replyState)
        }
        exporter.finishedSpanItems.size() == 1
    }

    void "synchronous publish failure records span error"() {
        given:
        def exporter = InMemorySpanExporter.create()
        def telemetry = new RabbitMQTelemetry(openTelemetry(exporter))
        def delegate = Mock(ReactivePublisher)
        def publisher = new TracingReactivePublisher(delegate, telemetry)
        def publishState = new RabbitPublishState("orders", "created", false, new AMQP.BasicProperties(), "hello".bytes)
        def failure = new IllegalStateException("boom")

        when:
        Mono.from(publisher.publish(publishState)).block()

        then:
        1 * delegate.publish(_) >> { throw failure }
        def e = thrown(IllegalStateException)
        e.is(failure)
        exporter.finishedSpanItems.size() == 1
        exporter.finishedSpanItems[0].status.statusCode.name() == "ERROR"
        exporter.finishedSpanItems[0].attributes.get(RabbitMQTelemetry.ERROR_TYPE) == IllegalStateException.name
    }

    void "asynchronous publish failure records span error"() {
        given:
        def exporter = InMemorySpanExporter.create()
        def telemetry = new RabbitMQTelemetry(openTelemetry(exporter))
        def delegate = Mock(ReactivePublisher)
        def publisher = new TracingReactivePublisher(delegate, telemetry)
        def publishState = new RabbitPublishState("orders", "created", false, new AMQP.BasicProperties(), "hello".bytes)

        when:
        Mono.from(publisher.publish(publishState)).block()

        then:
        1 * delegate.publish(_) >> Mono.error(new IllegalArgumentException("boom"))
        thrown(IllegalArgumentException)
        exporter.finishedSpanItems.size() == 1
        exporter.finishedSpanItems[0].status.statusCode.name() == "ERROR"
        exporter.finishedSpanItems[0].attributes.get(RabbitMQTelemetry.ERROR_TYPE) == IllegalArgumentException.name
    }

    void "publish takes its parent from the subscriber context across a scheduler hop"() {
        given:
        def exporter = InMemorySpanExporter.create()
        def openTelemetry = openTelemetry(exporter)
        def telemetry = new RabbitMQTelemetry(openTelemetry)
        def delegate = Mock(ReactivePublisher)
        def publisher = new TracingReactivePublisher(delegate, telemetry)
        def publishState = new RabbitPublishState("orders", "created", false, new AMQP.BasicProperties(), "hello".bytes)
        def parent = openTelemetry.getTracer("test").spanBuilder("parent").startSpan()
        def parentContext = io.opentelemetry.context.Context.root().with(parent)

        when: "the parent is only in the Reactor context, and the publisher is subscribed on another thread"
        Mono.from(publisher.publish(publishState))
            .subscribeOn(Schedulers.boundedElastic())
            .contextWrite { ReactorPropagation.addPropagatedContext(it, PropagatedContext.empty().plus(new OpenTelemetryPropagationContext(parentContext))) }
            .block()
        parent.end()

        then:
        1 * delegate.publish(_) >> Mono.empty()

        and: "the producer span ends in doFinally, which can run after block() returned"
        new PollingConditions(timeout: 5).eventually {
            assert exporter.finishedSpanItems.any { it.name == "rabbitmq publish" }
        }
        def producer = exporter.finishedSpanItems.find { it.name == "rabbitmq publish" }
        producer.traceId == parent.spanContext.traceId
        producer.parentSpanId == parent.spanContext.spanId
    }

    void "a propagator that throws ends the producer span exactly once"() {
        given:
        def exporter = InMemorySpanExporter.create()
        def spanProcessor = new CountingSpanProcessor()
        def failure = new IllegalStateException("propagator")
        def propagator = Stub(TextMapPropagator) {
            fields() >> []
            inject(_, _, _) >> { throw failure }
        }
        def telemetry = new RabbitMQTelemetry(openTelemetry(exporter, propagator, spanProcessor))
        def delegate = Mock(ReactivePublisher)
        def publisher = new TracingReactivePublisher(delegate, telemetry)
        def publishState = new RabbitPublishState("orders", "created", false, new AMQP.BasicProperties(), "hello".bytes)

        when:
        Mono.from(publisher.publish(publishState)).block()

        then:
        def e = thrown(IllegalStateException)
        e.is(failure)
        0 * delegate._
        spanProcessor.started.get() == 1
        spanProcessor.ended.get() == 1
        exporter.finishedSpanItems.size() == 1
        exporter.finishedSpanItems[0].status.statusCode.name() == "ERROR"
    }

    void "publish replaces forwarded propagation headers and keeps the application headers"() {
        given:
        def exporter = InMemorySpanExporter.create()
        def propagator = TextMapPropagator.composite(W3CTraceContextPropagator.instance, W3CBaggagePropagator.instance)
        def telemetry = new RabbitMQTelemetry(openTelemetry(exporter, propagator))
        def delegate = Mock(ReactivePublisher)
        def publisher = new TracingReactivePublisher(delegate, telemetry)
        def forwarded = [
            traceparent: "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
            tracestate : "stale=1",
            baggage    : "stale=1",
            existing   : "value"
        ]
        def publishState = new RabbitPublishState("orders", "created", false, new AMQP.BasicProperties.Builder().headers(forwarded).build(), "hello".bytes)
        Map<String, Object> sent = null

        when: "the current context has no trace state and no baggage"
        Mono.from(publisher.publish(publishState)).block()

        then:
        1 * delegate.publish(_) >> { RabbitPublishState state ->
            sent = state.properties.headers
            Mono.empty()
        }
        sent.traceparent != forwarded.traceparent
        sent.traceparent.contains(exporter.finishedSpanItems[0].spanId)
        !sent.containsKey("tracestate")
        !sent.containsKey("baggage")
        sent.existing == "value"
    }

    void "reactive publisher instrumentation preserves existing tracing wrapper"() {
        given:
        def telemetry = new RabbitMQTelemetry(openTelemetry(InMemorySpanExporter.create()))
        def delegate = Mock(ReactivePublisher)
        def publisher = new TracingReactivePublisher(delegate, telemetry)
        def instrumentation = new RabbitMQReactivePublisherTracingInstrumentation(telemetry)
        def event = Stub(BeanCreatedEvent) {
            getBean() >> publisher
        }

        expect:
        instrumentation.onCreated(event).is(publisher)
    }

    private static OpenTelemetry openTelemetry(InMemorySpanExporter exporter) {
        openTelemetry(exporter, [] as SpanProcessor[])
    }

    private static OpenTelemetry openTelemetry(InMemorySpanExporter exporter, SpanProcessor... spanProcessors) {
        openTelemetry(exporter, W3CTraceContextPropagator.instance, spanProcessors)
    }

    private static OpenTelemetry openTelemetry(InMemorySpanExporter exporter, TextMapPropagator propagator, SpanProcessor... spanProcessors) {
        def tracerProviderBuilder = SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter))
        spanProcessors.each { tracerProviderBuilder.addSpanProcessor(it) }
        OpenTelemetrySdk.builder()
            .setTracerProvider(tracerProviderBuilder.build())
            .setPropagators(ContextPropagators.create(propagator))
            .build()
    }

    private static final class CountingSpanProcessor implements SpanProcessor {
        final AtomicInteger started = new AtomicInteger()
        final AtomicInteger ended = new AtomicInteger()

        @Override
        void onStart(io.opentelemetry.context.Context parentContext, ReadWriteSpan span) {
            started.incrementAndGet()
        }

        @Override
        boolean isStartRequired() {
            true
        }

        @Override
        void onEnd(ReadableSpan span) {
            ended.incrementAndGet()
        }

        @Override
        boolean isEndRequired() {
            true
        }
    }
}
