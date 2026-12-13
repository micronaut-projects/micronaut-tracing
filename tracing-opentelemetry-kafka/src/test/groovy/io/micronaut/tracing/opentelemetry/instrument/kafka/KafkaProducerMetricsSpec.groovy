package io.micronaut.tracing.opentelemetry.instrument.kafka

import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.metrics.SdkMeterProvider
import io.opentelemetry.sdk.metrics.data.MetricData
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import org.apache.kafka.clients.producer.Callback
import org.apache.kafka.clients.producer.Producer
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.clients.producer.RecordMetadata
import org.apache.kafka.common.TopicPartition
import spock.lang.AutoCleanup
import spock.lang.Requires
import spock.lang.Specification

import java.util.concurrent.CompletableFuture
import java.util.concurrent.Future
import java.util.function.BiFunction

/**
 * The producer messaging metrics with the stable messaging semantic conventions, which the stableMessagingTest task
 * enables (otel.semconv-stability.opt-in=messaging).
 */
@Requires({ System.getProperty('otel.semconv-stability.opt-in') == 'messaging' })
class KafkaProducerMetricsSpec extends Specification {

    static final String SENT_MESSAGES = 'messaging.client.sent.messages'
    static final String OPERATION_DURATION = 'messaging.client.operation.duration'

    InMemorySpanExporter spans = InMemorySpanExporter.create()
    InMemoryMetricReader metrics = InMemoryMetricReader.create()

    @AutoCleanup
    OpenTelemetrySdk openTelemetry = OpenTelemetrySdk.builder()
        .setTracerProvider(SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(spans)).build())
        .setMeterProvider(SdkMeterProvider.builder().registerMetricReader(metrics).build())
        .build()

    KafkaTelemetry telemetry = KafkaTelemetry.create(openTelemetry, new KafkaTelemetryConfiguration(), [], [])

    ProducerRecord<String, String> record = new ProducerRecord<>('orders', 'key', 'value')

    void 'an acknowledged send records one sent message and one duration sample'() {
        given:
        def acknowledged = new RecordMetadata(new TopicPartition('orders', 0), 0, 0, 0, 3, 5)
        def callbackCalls = 0
        Callback callback = { m, e -> callbackCalls++ }
        BiFunction<ProducerRecord<String, String>, Callback, Future<RecordMetadata>> send = { r, Callback c ->
            c.onCompletion(acknowledged, null)
            CompletableFuture.completedFuture(acknowledged)
        }

        when:
        telemetry.buildAndInjectSpan(record, Mock(Producer), callback, send)
        def collected = metrics.collectAllMetrics()

        then:
        callbackCalls == 1
        spans.finishedSpanItems.size() == 1
        sentMessages(collected) == 1
        durationSamples(collected) == 1
    }

    void 'a send that fails synchronously records one duration sample and rethrows'() {
        given:
        BiFunction<ProducerRecord<String, String>, Callback, Future<RecordMetadata>> send = { r, Callback c ->
            throw new IllegalStateException('closed')
        }

        when:
        telemetry.buildAndInjectSpan(record, Mock(Producer), null, send)

        then:
        thrown(IllegalStateException)
        spans.finishedSpanItems.size() == 1
        durationSamples(metrics.collectAllMetrics()) == 1
    }

    void 'a send that reports the failure to the callback and throws records one duration sample'() {
        given:
        BiFunction<ProducerRecord<String, String>, Callback, Future<RecordMetadata>> send = { r, Callback c ->
            def error = new IllegalStateException('timeout')
            c.onCompletion(null, error)
            throw error
        }

        when:
        telemetry.buildAndInjectSpan(record, Mock(Producer), null, send)

        then:
        thrown(IllegalStateException)
        spans.finishedSpanItems.size() == 1
        durationSamples(metrics.collectAllMetrics()) == 1
    }

    void 'the producer interceptor records the sent message without a duration sample'() {
        when:
        telemetry.buildAndInjectSpan(record, 'client-1')
        def collected = metrics.collectAllMetrics()

        then:
        spans.finishedSpanItems.size() == 1
        sentMessages(collected) == 1
        durationSamples(collected) == 0
    }

    private static long sentMessages(Collection<MetricData> collected) {
        def metric = collected.find { it.name == SENT_MESSAGES }
        assert metric != null: "no ${SENT_MESSAGES} in ${collected*.name}"
        metric.longSumData.points.sum { it.value } as long
    }

    private static long durationSamples(Collection<MetricData> collected) {
        def metric = collected.find { it.name == OPERATION_DURATION }
        metric == null ? 0 : metric.histogramData.points.sum { it.count } as long
    }
}
