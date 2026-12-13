package io.micronaut.tracing.jms.app

import io.micronaut.context.annotation.Requires
import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.jms.annotations.JMSListener
import io.micronaut.jms.annotations.JMSProducer
import io.micronaut.jms.annotations.Queue
import io.micronaut.jms.annotations.Topic
import io.micronaut.jms.listener.GlobalJMSListenerSuccessHandler
import io.micronaut.jms.model.JMSDestinationType
import io.micronaut.jms.observation.JMSMessageObserver
import io.micronaut.jms.observation.JMSObservation
import io.micronaut.jms.model.JMSHeaders
import io.micronaut.messaging.annotation.MessageBody
import io.micronaut.messaging.annotation.MessageHeader
import io.micronaut.tracing.annotation.NewSpan
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext
import io.opentelemetry.api.trace.Span
import jakarta.inject.Singleton
import jakarta.jms.Message
import jakarta.jms.Session
import jakarta.jms.TextMessage

import java.util.concurrent.ConcurrentHashMap

import static io.micronaut.jms.activemq.classic.configuration.ActiveMqClassicConfiguration.CONNECTION_FACTORY_BEAN_NAME

// The test beans live outside the instrumentation package, so that disabling the instrumentation
// (a package requirement) does not disable them.

@Requires(property = "spec.name", value = "JmsTelemetrySpec")
@JMSProducer(CONNECTION_FACTORY_BEAN_NAME)
interface TextProducer {

    @Queue("queue_text")
    void send(@MessageBody String body)

    @Queue("queue_text")
    void sendCorrelated(@MessageBody String body, @MessageHeader(JMSHeaders.JMS_CORRELATION_ID) String correlationId)

    @Topic("topic_text")
    void publish(@MessageBody String body)

    @Queue("queue_failing")
    void fail(@MessageBody String body)

    @Queue("queue_error")
    void error(@MessageBody String body)

    @Queue("queue_send_error")
    void sendError(@MessageBody String body)
}

@Requires(property = "spec.name", value = "JmsTelemetrySpec")
@Singleton
class TextService {

    private final TextProducer producer

    TextService(TextProducer producer) {
        this.producer = producer
    }

    @NewSpan("send-text")
    void send(String body) {
        producer.send(body)
    }
}

@Requires(property = "spec.name", value = "JmsTelemetrySpec")
@JMSListener(CONNECTION_FACTORY_BEAN_NAME)
class TextListener {

    final List<String> messages = [].asSynchronized()
    final Map<String, String> spanIds = new ConcurrentHashMap<>()
    final Map<String, String> propagatedSpanIds = new ConcurrentHashMap<>()

    @Queue("queue_text")
    void receive(@MessageBody String body) {
        record(body)
    }

    @Topic("topic_text")
    void receiveTopic(@MessageBody String body) {
        record(body)
    }

    @Queue("queue_failing")
    void receiveFailing(@MessageBody String body) {
        throw new IllegalStateException("Failed to process " + body)
    }

    @Queue("queue_error")
    void receiveError(@MessageBody String body) {
        throw new AssertionError("Failed to process " + body)
    }

    private void record(String body) {
        spanIds[body] = Span.current().spanContext.spanId
        PropagatedContext.find()
                .flatMap { it.find(OpenTelemetryPropagationContext) }
                .ifPresent { propagatedSpanIds[body] = Span.fromContext(it.context()).spanContext.spanId }
        messages << body
    }
}

/**
 * A success handler of every listener, which records the span current when it runs.
 */
@Requires(property = "spec.name", value = "JmsTelemetrySpec")
@Singleton
class SpanRecordingSuccessHandler implements GlobalJMSListenerSuccessHandler {

    final Map<String, String> spanIds = new ConcurrentHashMap<>()

    @Override
    void handle(Session session, Message message) {
        if (message instanceof TextMessage text) {
            spanIds[text.text] = Span.current().spanContext.spanId
        }
    }
}

/**
 * An observer that runs after the tracing one and fails the sends to {@code queue_send_error} with an error.
 */
@Requires(property = "spec.name", value = "JmsTelemetrySpec")
@Singleton
class FailingSendObserver implements JMSMessageObserver {

    @Override
    JMSObservation send(JMSDestinationType destinationType, String destination) {
        if (destination == "queue_send_error") {
            throw new AssertionError("Failed to send to " + destination)
        }
        null
    }

    @Override
    int getOrder() {
        LOWEST_PRECEDENCE
    }
}
