package io.micronaut.tracing.opentelemetry.instrument.jms

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Property
import io.micronaut.jms.model.JMSDestinationType
import io.micronaut.jms.observation.JMSMessageObserver
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import io.micronaut.test.support.TestPropertyProvider
import io.micronaut.tracing.jms.app.TextListener
import io.micronaut.tracing.jms.app.TextProducer
import io.micronaut.tracing.jms.app.SpanRecordingSuccessHandler
import io.micronaut.tracing.jms.app.TextService
import io.micronaut.tracing.opentelemetry.test.TestSpans
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.sdk.trace.data.SpanData
import jakarta.inject.Inject
import jakarta.jms.Message
import jakarta.jms.TemporaryQueue
import jakarta.jms.TemporaryTopic
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

@MicronautTest
@Property(name = "spec.name", value = "JmsTelemetrySpec")
class JmsTelemetrySpec extends Specification implements TestPropertyProvider {

    static final AttributeKey<String> MESSAGING_SYSTEM = AttributeKey.stringKey("messaging.system")
    static final AttributeKey<String> MESSAGING_DESTINATION_NAME = AttributeKey.stringKey("messaging.destination.name")
    static final AttributeKey<String> MESSAGING_OPERATION = AttributeKey.stringKey("messaging.operation")
    static final AttributeKey<String> MESSAGING_OPERATION_NAME = AttributeKey.stringKey("messaging.operation.name")
    static final AttributeKey<String> MESSAGING_MESSAGE_ID = AttributeKey.stringKey("messaging.message.id")
    static final AttributeKey<Boolean> MESSAGING_DESTINATION_TEMPORARY = AttributeKey.booleanKey("messaging.destination.temporary")

    @Inject
    TestSpans spans

    @Inject
    TextProducer producer

    @Inject
    TextService textService

    @Inject
    TextListener listener

    @Inject
    ApplicationContext context

    @Inject
    SpanRecordingSuccessHandler successHandler

    PollingConditions conditions = new PollingConditions(timeout: 30)

    void setup() {
        listener.messages.clear()
    }

    @Override
    Map<String, String> getProperties() {
        brokerProperties()
    }

    static Map<String, String> brokerProperties() {
        String broker = UUID.randomUUID().toString().replace('-', '')
        [
                'micronaut.jms.activemq.classic.enabled'         : 'true',
                'micronaut.jms.activemq.classic.connection-string': "vm://${broker}?broker.persistent=false&broker.useJmx=false".toString(),
                'micronaut.jms.activemq.classic.username'        : 'activemq',
                'micronaut.jms.activemq.classic.password'        : 'activemq',
                'otel.register.global'                           : 'false',
                'otel.traces.exporter'                           : 'none',
        ]
    }

    void "the instrumentation is a message observer of Micronaut JMS"() {
        expect:
        context.getBeansOfType(JMSMessageObserver).any { it instanceof JmsTelemetry }
    }

    void "a message sent inside a span is processed by the listener in the same trace"() {
        when:
        textService.send("hello")
        List<SpanData> finished = awaitSpans { List<SpanData> s -> s.any { it.kind == SpanKind.CONSUMER } }
        SpanData parent = finished.find { it.name.endsWith("send-text") }
        SpanData publish = finished.find { it.kind == SpanKind.PRODUCER }
        SpanData process = finished.find { it.kind == SpanKind.CONSUMER }

        then:
        listener.messages == ["hello"]
        parent != null
        publish.name == "queue_text publish"
        publish.traceId == parent.traceId
        publish.parentSpanId == parent.spanId
        process.name == "queue_text process"
        process.traceId == publish.traceId
        process.parentSpanId == publish.spanId
        process.parentSpanContext.remote

        and: 'the messaging attributes are recorded'
        publish.attributes.get(MESSAGING_SYSTEM) == "jms"
        publish.attributes.get(MESSAGING_DESTINATION_NAME) == "queue_text"
        operation(publish) == "publish"
        publish.attributes.get(MESSAGING_MESSAGE_ID) != null
        process.attributes.get(MESSAGING_SYSTEM) == "jms"
        process.attributes.get(MESSAGING_DESTINATION_NAME) == "queue_text"
        operation(process) == "process"
        process.attributes.get(MESSAGING_MESSAGE_ID) == publish.attributes.get(MESSAGING_MESSAGE_ID)

        and: 'the consumer span is current in the listener, also through the propagated context'
        listener.spanIds["hello"] == process.spanId
        listener.propagatedSpanIds["hello"] == process.spanId

        and: 'and in the global success handlers'
        successHandler.spanIds["hello"] == process.spanId
    }

    void "an error thrown by the listener is recorded on the consumer span"() {
        when:
        producer.error("fatal")
        List<SpanData> finished = awaitSpans { List<SpanData> s -> s.any { it.kind == SpanKind.CONSUMER } }
        SpanData publish = finished.find { it.kind == SpanKind.PRODUCER }
        SpanData process = finished.find { it.kind == SpanKind.CONSUMER }

        then:
        process.name == "queue_error process"
        process.parentSpanId == publish.spanId
        process.status.statusCode == StatusCode.ERROR
        process.events.any { it.name == "exception" && it.attributes.get(AttributeKey.stringKey("exception.type")) == AssertionError.name }
    }

    void "the JMS correlation ID is the conversation ID of the producer and consumer spans"() {
        when:
        producer.sendCorrelated("correlated", "order-42")
        List<SpanData> finished = awaitSpans { List<SpanData> s -> s.any { it.kind == SpanKind.CONSUMER } }
        SpanData publish = finished.find { it.kind == SpanKind.PRODUCER }
        SpanData process = finished.find { it.kind == SpanKind.CONSUMER }

        then: 'the message, with its correlation ID, only exists once the producer span has started'
        publish.attributes.get(JmsTelemetry.CONVERSATION_ID) == "order-42"
        process.attributes.get(JmsTelemetry.CONVERSATION_ID) == "order-42"
    }

    void "a producer span without a correlation ID has no conversation ID"() {
        when:
        producer.send("uncorrelated")
        List<SpanData> finished = awaitSpans { List<SpanData> s -> s.any { it.kind == SpanKind.CONSUMER } }

        then:
        finished.find { it.kind == SpanKind.PRODUCER }.attributes.get(JmsTelemetry.CONVERSATION_ID) == null
    }

    void "an error that fails a send is recorded on the producer span"() {
        when:
        producer.sendError("fatal")

        then:
        thrown(AssertionError)

        when:
        SpanData publish = awaitSpans { List<SpanData> s -> s.any { it.kind == SpanKind.PRODUCER } }
            .find { it.kind == SpanKind.PRODUCER }

        then:
        publish.name == "queue_send_error publish"
        publish.status.statusCode == StatusCode.ERROR
        publish.events.any { it.name == "exception" && it.attributes.get(AttributeKey.stringKey("exception.type")) == AssertionError.name }
    }

    void "the trace context is propagated whether the producer sessions are pooled (#pooled) or not"() {
        given:
        ApplicationContext other = ApplicationContext.run(brokerProperties() + [
                'spec.name'                                : 'JmsTelemetrySpec',
                'micronaut.jms.producer-sessions.enabled': pooled.toString(),
        ])
        TestSpans testSpans = other.getBean(TestSpans)

        when:
        other.getBean(TextService).send("pooled-" + pooled)
        new PollingConditions(timeout: 30).eventually {
            assert testSpans.finishedSpans().any { it.kind == SpanKind.CONSUMER }
        }
        List<SpanData> finished = testSpans.finishedSpans()
        SpanData parent = finished.find { it.name.endsWith("send-text") }
        SpanData publish = finished.find { it.kind == SpanKind.PRODUCER }
        SpanData process = finished.find { it.kind == SpanKind.CONSUMER }

        then:
        publish.parentSpanId == parent.spanId
        process.parentSpanId == publish.spanId

        cleanup:
        other?.close()

        where:
        pooled << [true, false]
    }

    void "a message sent outside a span starts a new trace"() {
        when:
        producer.send("root")
        List<SpanData> finished = awaitSpans { List<SpanData> s -> s.any { it.kind == SpanKind.CONSUMER } }
        SpanData publish = finished.find { it.kind == SpanKind.PRODUCER }
        SpanData process = finished.find { it.kind == SpanKind.CONSUMER }

        then:
        !publish.parentSpanContext.valid
        process.parentSpanId == publish.spanId
    }

    void "messages sent to a topic are traced"() {
        when:
        producer.publish("news")
        List<SpanData> finished = awaitSpans { List<SpanData> s -> s.any { it.kind == SpanKind.CONSUMER } }
        SpanData publish = finished.find { it.kind == SpanKind.PRODUCER }
        SpanData process = finished.find { it.kind == SpanKind.CONSUMER }

        then:
        listener.messages == ["news"]
        publish.name == "topic_text publish"
        publish.attributes.get(MESSAGING_DESTINATION_NAME) == "topic_text"
        process.name == "topic_text process"
        process.parentSpanId == publish.spanId
    }

    void "an error thrown by the listener is recorded on the consumer span"() {
        when:
        producer.fail("boom")
        List<SpanData> finished = awaitSpans { List<SpanData> s -> s.any { it.kind == SpanKind.CONSUMER } }
        SpanData publish = finished.find { it.kind == SpanKind.PRODUCER }
        SpanData process = finished.find { it.kind == SpanKind.CONSUMER }

        then:
        process.name == "queue_failing process"
        process.parentSpanId == publish.spanId
        process.status.statusCode == StatusCode.ERROR
        process.events.any { it.name == "exception" }
        publish.status.statusCode == StatusCode.UNSET
    }

    void "a message received from a temporary #type is traced with a temporary destination"() {
        given:
        JmsTelemetry telemetry = context.getBean(JmsTelemetry)
        spans.reset()
        Message message = Stub {
            getJMSDestination() >> destination
            getJMSMessageID() >> 'ID:temporary'
        }

        when: 'Micronaut JMS notifies the observer of the message processed by a listener'
        telemetry.process(type, 'ID:temporary-destination', message).complete(null)
        // the span is exported when it ends, by the simple span processor of the test support
        SpanData consumer = spans.finishedSpans().find {
            it.kind == SpanKind.CONSUMER && it.attributes.get(MESSAGING_MESSAGE_ID) == 'ID:temporary'
        }

        then:
        consumer != null
        consumer.attributes.get(MESSAGING_DESTINATION_TEMPORARY)

        where:
        type                     | destination
        JMSDestinationType.QUEUE | Stub(TemporaryQueue)
        JMSDestinationType.TOPIC | Stub(TemporaryTopic)
    }

    void "the instrumentation can be disabled"() {
        given:
        ApplicationContext disabled = ApplicationContext.run(brokerProperties() + [
                'spec.name'                       : 'JmsTelemetrySpec',
                'otel.instrumentation.jms.enabled': 'false',
        ])
        TestSpans testSpans = disabled.getBean(TestSpans)
        TextListener disabledListener = disabled.getBean(TextListener)

        when:
        disabled.getBean(TextProducer).send("untraced")

        then:
        conditions.eventually {
            assert disabledListener.messages == ["untraced"]
        }
        !disabled.containsBean(JmsTelemetry)
        testSpans.finishedSpans().findAll { it.kind in [SpanKind.PRODUCER, SpanKind.CONSUMER] }.isEmpty()

        cleanup:
        disabled?.close()
    }

    private List<SpanData> awaitSpans(Closure<Boolean> condition) {
        long deadline = System.nanoTime() + TestSpans.DEFAULT_TIMEOUT.toNanos() * 3
        while (System.nanoTime() < deadline) {
            List<SpanData> finished = spans.finishedSpans()
            if (condition.call(finished)) {
                return finished
            }
            Thread.sleep(50)
        }
        throw new AssertionError("Spans not finished: " + spans.finishedSpans())
    }

    private static String operation(SpanData span) {
        span.attributes.get(MESSAGING_OPERATION_NAME) ?: span.attributes.get(MESSAGING_OPERATION)
    }
}
