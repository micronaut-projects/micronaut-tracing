package io.micronaut.tracing.opentelemetry.instrument.rabbitmq;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Consumer;
import com.rabbitmq.client.Envelope;
import com.rabbitmq.client.RecoverableChannel;
import com.rabbitmq.client.ShutdownSignalException;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Wraps plain and recoverable channels, which in a native executable must work without dynamic proxies.
 */
class RabbitMQChannelWrapperTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";

    @Test
    void plainChannel() throws Exception {
        assertWrappedAndTraced(false);
    }

    @Test
    void recoverableChannel() throws Exception {
        assertWrappedAndTraced(true);
    }

    private static void assertWrappedAndTraced(boolean recoverable) throws Exception {
        InMemorySpanExporter exporter = InMemorySpanExporter.create();
        RabbitMQTelemetry telemetry = new RabbitMQTelemetry(OpenTelemetrySdk.builder()
            .setTracerProvider(SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(exporter)).build())
            .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance()))
            .build());
        StubChannel delegate = recoverable ? new StubRecoverableChannel() : new StubChannel();
        AtomicReference<String> listenerTraceId = new AtomicReference<>();

        Channel channel = telemetry.wrap(delegate);
        channel.basicConsume("orders", true, new TraceIdConsumer(listenerTraceId));
        delegate.consumer.handleDelivery("consumer-tag", new Envelope(1L, false, "", "orders"),
            new AMQP.BasicProperties.Builder().headers(Map.of("traceparent", "00-" + TRACE_ID + "-00f067aa0ba902b7-01")).build(),
            "body".getBytes());

        assertEquals(recoverable, channel instanceof RecoverableChannel);
        assertSame(delegate, telemetry.unwrap(channel));
        assertInstanceOf(TracingConsumer.class, delegate.consumer);
        assertEquals(TRACE_ID, listenerTraceId.get());
        SpanData span = exporter.getFinishedSpanItems().get(0);
        assertEquals("rabbitmq process", span.getName());
        assertEquals(TRACE_ID, span.getTraceId());
    }

    private record TraceIdConsumer(AtomicReference<String> traceId) implements Consumer {

        @Override
        public void handleDelivery(String consumerTag, Envelope envelope, AMQP.BasicProperties properties, byte[] body) {
            traceId.set(Span.current().getSpanContext().getTraceId());
        }

        @Override
        public void handleConsumeOk(String consumerTag) {
        }

        @Override
        public void handleCancelOk(String consumerTag) {
        }

        @Override
        public void handleCancel(String consumerTag) {
        }

        @Override
        public void handleShutdownSignal(String consumerTag, ShutdownSignalException sig) {
        }

        @Override
        public void handleRecoverOk(String consumerTag) {
        }
    }
}
