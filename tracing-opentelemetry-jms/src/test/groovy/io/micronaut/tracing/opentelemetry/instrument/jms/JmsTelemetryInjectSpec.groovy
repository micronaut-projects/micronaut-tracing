package io.micronaut.tracing.opentelemetry.instrument.jms

import com.amazon.sqs.javamessaging.message.SQSTextMessage
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.SpanContext
import io.opentelemetry.api.trace.TraceFlags
import io.opentelemetry.api.trace.TraceState
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator
import io.opentelemetry.context.Context
import io.opentelemetry.context.propagation.ContextPropagators
import jakarta.jms.Message
import org.apache.activemq.command.ActiveMQTextMessage
import spock.lang.Specification

/**
 * The trace context is written into the message unless the provider would reject the message with it.
 */
class JmsTelemetryInjectSpec extends Specification {

    JmsTelemetry telemetry = new JmsTelemetry(OpenTelemetry.propagating(ContextPropagators.create(W3CTraceContextPropagator.instance)))

    Context context = Context.root().with(Span.wrap(SpanContext.create(
            "0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331", TraceFlags.sampled, TraceState.default)))

    void "the trace context is added to a message"() {
        given:
        Message message = withProperties(new ActiveMQTextMessage(), 10)

        when:
        telemetry.inject(context, message)

        then: 'a provider other than Amazon SQS has no limit'
        message.getStringProperty("traceparent") == "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"
    }

    void "the trace context is added to an Amazon SQS message with room for it"() {
        given:
        Message message = withProperties(new SQSTextMessage(), JmsTelemetry.SQS_MAX_PROPERTIES - 1)

        when:
        telemetry.inject(context, message)

        then:
        message.getStringProperty("traceparent") != null
    }

    void "the trace context is not added to an Amazon SQS message at the attribute limit"() {
        given:
        Message message = withProperties(new SQSTextMessage(), JmsTelemetry.SQS_MAX_PROPERTIES)

        when:
        telemetry.inject(context, message)

        then: 'the message is sent without the trace context rather than rejected'
        message.getStringProperty("traceparent") == null
        applicationProperties(message).size() == JmsTelemetry.SQS_MAX_PROPERTIES
    }

    void "the trace context of an Amazon SQS message at the limit is replaced"() {
        given:
        Message message = withProperties(new SQSTextMessage(), JmsTelemetry.SQS_MAX_PROPERTIES - 1)
        message.setStringProperty("traceparent", "00-00000000000000000000000000000001-0000000000000001-01")

        when:
        telemetry.inject(context, message)

        then:
        message.getStringProperty("traceparent") == "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"
    }

    void "nothing is added without a span"() {
        given:
        Message message = new ActiveMQTextMessage()

        when:
        telemetry.inject(Context.root(), message)

        then:
        applicationProperties(message).isEmpty()
    }

    private static List<String> applicationProperties(Message message) {
        Collections.list(message.getPropertyNames()).collect { it as String }.findAll { !it.startsWith("JMSX") }
    }

    private static Message withProperties(Message message, int count) {
        count.times { message.setStringProperty("p" + it, "v") }
        message
    }
}
