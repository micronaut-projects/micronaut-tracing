package io.micronaut.tracing.opentelemetry.instrument.jms

import com.amazon.sqs.javamessaging.ProviderConfiguration
import com.amazon.sqs.javamessaging.SQSConnectionFactory
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.SpanContext
import io.opentelemetry.api.trace.TraceFlags
import io.opentelemetry.api.trace.TraceState
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator
import io.opentelemetry.context.Context
import io.opentelemetry.context.propagation.ContextPropagators
import jakarta.jms.Connection
import jakarta.jms.Message
import jakarta.jms.MessageProducer
import jakarta.jms.Session
import org.apache.activemq.command.ActiveMQTextMessage
import software.amazon.awssdk.services.sqs.SqsClient
import software.amazon.awssdk.services.sqs.model.GetQueueUrlRequest
import software.amazon.awssdk.services.sqs.model.GetQueueUrlResponse
import software.amazon.awssdk.services.sqs.model.SendMessageRequest
import software.amazon.awssdk.services.sqs.model.SendMessageResponse
import spock.lang.Specification

/**
 * The trace context is written into the message unless the provider would reject the message with it.
 *
 * <p>The Amazon SQS cases send through the real SQS JMS provider and check the message attributes of its
 * outgoing request: SQS rejects a message with more than {@link JmsTelemetry#SQS_MAX_PROPERTIES}.</p>
 */
class JmsTelemetryInjectSpec extends Specification {

    static final String TRACEPARENT = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"

    JmsTelemetry telemetry = new JmsTelemetry(OpenTelemetry.propagating(ContextPropagators.create(W3CTraceContextPropagator.instance)))

    Context context = Context.root().with(Span.wrap(SpanContext.create(
            "0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331", TraceFlags.sampled, TraceState.default)))

    List<SendMessageRequest> sent = []
    Connection connection
    Session session
    MessageProducer producer

    void setup() {
        SqsClient sqs = Stub {
            getQueueUrl(_ as GetQueueUrlRequest) >> { GetQueueUrlRequest request ->
                GetQueueUrlResponse.builder().queueUrl("https://sqs.example/" + request.queueName()).build()
            }
            sendMessage(_ as SendMessageRequest) >> { SendMessageRequest request ->
                sent << request
                SendMessageResponse.builder().messageId("id").build()
            }
        }
        connection = new SQSConnectionFactory(new ProviderConfiguration(), sqs).createConnection()
        session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE)
        producer = session.createProducer(session.createQueue("orders"))
    }

    void cleanup() {
        connection?.close()
    }

    void "the trace context is added to a message"() {
        given:
        Message message = withProperties(new ActiveMQTextMessage(), 10)

        when:
        telemetry.inject(context, message)

        then: 'a provider other than Amazon SQS has no limit'
        message.getStringProperty("traceparent") == TRACEPARENT
    }

    void "the trace context is added to an Amazon SQS message when its request has room for it: #description"() {
        given:
        Message message = sqsMessage(properties, correlationId, replyTo, groupId)

        when:
        telemetry.inject(context, message)
        producer.send(message)

        then:
        def attributes = sent[0].messageAttributes()
        attributes.size() == JmsTelemetry.SQS_MAX_PROPERTIES
        attributes.traceparent.stringValue() == TRACEPARENT

        where:
        description                           | properties | correlationId | replyTo | groupId
        'application properties'              | 8          | false         | false   | false
        'a correlation ID'                    | 7          | true          | false   | false
        'an SQS reply-to queue'               | 6          | false         | true    | false
        'a forwarded JMSX property'           | 7          | false         | false   | true
        'all of them'                         | 4          | true          | true    | true
    }

    void "the trace context is not added to an Amazon SQS message whose request is at the limit: #description"() {
        given:
        Message message = sqsMessage(properties, correlationId, replyTo, groupId)

        when:
        telemetry.inject(context, message)
        producer.send(message)

        then: 'the message is sent without the trace context rather than rejected'
        def attributes = sent[0].messageAttributes()
        attributes.size() == JmsTelemetry.SQS_MAX_PROPERTIES
        !attributes.containsKey("traceparent")

        where:
        description                           | properties | correlationId | replyTo | groupId
        'nine application properties'         | 9          | false         | false   | false
        'a correlation ID'                    | 8          | true          | false   | false
        'an SQS reply-to queue'               | 7          | false         | true    | false
        'a forwarded JMSX property'           | 8          | false         | false   | true
        'all of them'                         | 5          | true          | true    | true
    }

    void "the deduplication ID of an Amazon SQS message is not counted: it is not sent as a message attribute"() {
        given:
        Message message = sqsMessage(8, false, false, false)
        message.setStringProperty("JMS_SQS_DeduplicationId", "dedup")

        when:
        telemetry.inject(context, message)
        producer.send(message)

        then:
        def attributes = sent[0].messageAttributes()
        attributes.size() == JmsTelemetry.SQS_MAX_PROPERTIES
        attributes.traceparent.stringValue() == TRACEPARENT
    }

    void "provider attributes copied from another Amazon SQS message are counted once: #description"() {
        given: 'a message built from the properties of a received message, which include the provider attributes'
        Message message = sqsMessage(properties, correlationId, replyTo, false)
        message.setStringProperty("JMS_SQSMessageType", "text")
        if (correlationId) {
            message.setStringProperty("JMS_SQSCorrelationID", "correlation")
        }
        if (replyTo) {
            message.setStringProperty("JMS_SQSReplyToQueueName", "replies")
            message.setStringProperty("JMS_SQSReplyToQueueURL", "https://sqs.example/replies")
        }

        when:
        telemetry.inject(context, message)
        producer.send(message)

        then: 'the provider replaces the copied attributes, so the trace context takes the tenth slot'
        def attributes = sent[0].messageAttributes()
        attributes.size() == JmsTelemetry.SQS_MAX_PROPERTIES
        attributes.traceparent.stringValue() == TRACEPARENT

        where:
        description                     | properties | correlationId | replyTo
        'the message type'              | 8          | false         | false
        'all provider attributes'       | 5          | true          | true
    }

    void "the trace context of an Amazon SQS message at the limit is replaced"() {
        given:
        Message message = sqsMessage(8, false, false, false)
        message.setStringProperty("traceparent", "00-00000000000000000000000000000001-0000000000000001-01")

        when:
        telemetry.inject(context, message)
        producer.send(message)

        then:
        def attributes = sent[0].messageAttributes()
        attributes.size() == JmsTelemetry.SQS_MAX_PROPERTIES
        attributes.traceparent.stringValue() == TRACEPARENT
    }

    void "nothing is added without a span"() {
        given:
        Message message = new ActiveMQTextMessage()

        when:
        telemetry.inject(Context.root(), message)

        then:
        applicationProperties(message).isEmpty()
    }

    private Message sqsMessage(int properties, boolean correlationId, boolean replyTo, boolean groupId) {
        Message message = withProperties(session.createTextMessage("body"), properties)
        if (correlationId) {
            message.JMSCorrelationID = "correlation"
        }
        if (replyTo) {
            message.JMSReplyTo = session.createQueue("replies")
        }
        if (groupId) {
            message.setStringProperty("JMSXGroupID", "group")
        }
        message
    }

    private static List<String> applicationProperties(Message message) {
        Collections.list(message.getPropertyNames()).collect { it as String }.findAll { !it.startsWith("JMSX") }
    }

    private static Message withProperties(Message message, int count) {
        count.times { message.setStringProperty("p" + it, "v") }
        message
    }
}
