package io.micronaut.tracing.opentelemetry.instrument.kafka

import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator
import io.opentelemetry.context.propagation.ContextPropagators
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.producer.Callback
import org.apache.kafka.clients.producer.Producer
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.clients.producer.RecordMetadata
import spock.lang.AutoCleanup
import spock.lang.Specification

import java.util.concurrent.Future
import java.util.function.BiFunction

/**
 * The spans of records sent and processed without a Kafka client instance.
 */
class KafkaTelemetrySpanSpec extends Specification {

    InMemorySpanExporter exporter = InMemorySpanExporter.create()

    @AutoCleanup
    OpenTelemetrySdk openTelemetry = OpenTelemetrySdk.builder()
        .setTracerProvider(SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(exporter)).build())
        .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance()))
        .build()

    KafkaTelemetry telemetry = KafkaTelemetry.create(openTelemetry, new KafkaTelemetryConfiguration(), [], [])

    void 'a producer record sent by client id has a producer span whose context is injected into the record'() {
        given:
        def record = new ProducerRecord<String, String>('orders', 'key', 'value')

        when:
        telemetry.buildAndInjectSpan(record, 'client-1')

        then:
        exporter.finishedSpanItems.size() == 1
        with(exporter.finishedSpanItems[0]) {
            kind == SpanKind.PRODUCER
            name == 'orders publish'
            new String(record.headers().lastHeader('traceparent').value()).contains(traceId)
        }
    }

    void 'consumer records processed by consumer group have a consumer span each'() {
        given:
        def records = [
            new ConsumerRecord<String, String>('orders', 0, 0L, 'key', 'one'),
            new ConsumerRecord<String, String>('orders', 0, 1L, 'key', 'two')
        ]

        when:
        telemetry.buildAndFinishSpan(records, 'group-1', 'client-1')

        then:
        exporter.finishedSpanItems.size() == 2
        exporter.finishedSpanItems.every { it.kind == SpanKind.CONSUMER && it.name == 'orders process' }
    }

    void 'a wrapped send without a send function ends its producer span immediately'() {
        when:
        def future = telemetry.buildAndInjectSpan(new ProducerRecord<String, String>('orders', 'key', 'value'), Mock(Producer), null, null)

        then:
        future.get() == null
        exporter.finishedSpanItems.size() == 1
        exporter.finishedSpanItems[0].kind == SpanKind.PRODUCER
    }

    void 'a wrapped send that fails synchronously ends its producer span once with the error and rethrows it'() {
        given:
        def error = new IllegalStateException('closed')
        BiFunction<ProducerRecord<String, String>, Callback, Future<RecordMetadata>> send = { r, Callback c ->
            if (reportToCallback) {
                c.onCompletion(null, error)
            }
            throw error
        }

        when:
        telemetry.buildAndInjectSpan(new ProducerRecord<String, String>('orders', 'key', 'value'), Mock(Producer), null, send)

        then:
        def thrown = thrown(IllegalStateException)
        thrown.is(error)
        exporter.finishedSpanItems.size() == 1
        exporter.finishedSpanItems[0].status.statusCode == StatusCode.ERROR

        where:
        reportToCallback << [false, true]
    }
}
