package io.micronaut.tracing.opentelemetry.instrument.kafka

import io.opentelemetry.api.OpenTelemetry
import org.apache.kafka.clients.consumer.Consumer
import org.apache.kafka.clients.consumer.ConsumerGroupMetadata
import org.apache.kafka.clients.producer.Callback
import org.apache.kafka.clients.producer.Producer
import org.apache.kafka.clients.producer.ProducerRecord
import spock.lang.Specification

class MicronautOtelKafkaProducerSpec extends Specification {

    def producer = Mock(Producer)

    def kafkaTelemetry = new KafkaTelemetry(
            Mock(OpenTelemetry),
            Mock(io.opentelemetry.instrumentation.api.instrumenter.Instrumenter),
            Mock(io.opentelemetry.instrumentation.api.instrumenter.Instrumenter),
            new ArrayList<KafkaTelemetryProducerTracingFilter>(),
            new ArrayList<KafkaTelemetryConsumerTracingFilter>(),
            Mock(KafkaTelemetryConfiguration),
            true
    )

    void "test otel kafka consumer wrapper" () {
        def micronautProducer = new MicronautOtelKafkaProducer(producer, kafkaTelemetry)

        when:
        micronautProducer.metrics()

        then:
        1 * producer.metrics()

        when:
        micronautProducer.close(null)

        then:
        1 * producer.close(null)

        when:
        micronautProducer.close()

        then:
        1 * producer.close()

        when:
        micronautProducer.abortTransaction()

        then:
        1 * producer.abortTransaction()

        when:
        micronautProducer.beginTransaction()

        then:
        1 * producer.beginTransaction()

        when:
        micronautProducer.commitTransaction()

        then:
        1 * producer.commitTransaction()

        when:
        micronautProducer.flush()

        then:
        1 * producer.flush()

        when:
        micronautProducer.initTransactions()

        then:
        1 * producer.initTransactions()

        when:
        micronautProducer.partitionsFor(null)

        then:
        1 * producer.partitionsFor(null)

        when:
        micronautProducer.sendOffsetsToTransaction(null, (ConsumerGroupMetadata) null)

        then:
        1 * producer.sendOffsetsToTransaction(null, null)

        when:
        micronautProducer.registerMetricForSubscription(null)

        then:
        1 * producer.registerMetricForSubscription(null)

        when:
        micronautProducer.unregisterMetricFromSubscription(null)

        then:
        1 * producer.unregisterMetricFromSubscription(null)

    }

    void "an excluded send forwards the callback to the producer"() {
        given:
        def configuration = Mock(KafkaTelemetryConfiguration) {
            getExcludedTopics() >> (['excluded'] as Set)
            getIncludedTopics() >> ([] as Set)
        }
        def telemetry = new KafkaTelemetry(
                Mock(OpenTelemetry),
                Mock(io.opentelemetry.instrumentation.api.instrumenter.Instrumenter),
                Mock(io.opentelemetry.instrumentation.api.instrumenter.Instrumenter),
                new ArrayList<KafkaTelemetryProducerTracingFilter>(),
                new ArrayList<KafkaTelemetryConsumerTracingFilter>(),
                configuration,
                true
        )
        def micronautProducer = new MicronautOtelKafkaProducer(producer, telemetry)
        def record = new ProducerRecord('excluded', 'key', 'value')
        Callback callback = { m, e -> }

        when:
        micronautProducer.send(record, callback)

        then:
        1 * producer.send(record, callback)
        0 * producer.send(record)
    }

}
