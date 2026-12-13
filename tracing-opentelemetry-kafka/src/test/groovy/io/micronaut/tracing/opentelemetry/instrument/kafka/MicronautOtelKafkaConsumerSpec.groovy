package io.micronaut.tracing.opentelemetry.instrument.kafka

import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.core.propagation.PropagatedContextConfiguration
import io.micronaut.core.propagation.PropagatedContextElement
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator
import io.opentelemetry.context.propagation.ContextPropagators
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import io.opentelemetry.context.Context
import io.opentelemetry.context.ContextKey
import io.opentelemetry.instrumentation.api.instrumenter.Instrumenter
import org.apache.kafka.clients.consumer.CloseOptions
import org.apache.kafka.clients.consumer.Consumer
import org.apache.kafka.clients.consumer.ConsumerGroupMetadata
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.consumer.ConsumerRecords
import org.apache.kafka.clients.consumer.OffsetAndMetadata
import org.apache.kafka.clients.consumer.SubscriptionPattern
import org.apache.kafka.common.TopicPartition
import spock.lang.Specification

import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class MicronautOtelKafkaConsumerSpec extends Specification {

    def consumer = Mock(Consumer)

    def kafkaTelemetry = new KafkaTelemetry(
            Mock(OpenTelemetry),
            Mock(io.opentelemetry.instrumentation.api.instrumenter.Instrumenter),
            Mock(io.opentelemetry.instrumentation.api.instrumenter.Instrumenter),
            new ArrayList<KafkaTelemetryProducerTracingFilter>(),
            new ArrayList<KafkaTelemetryConsumerTracingFilter>(),
            Mock(KafkaTelemetryConfiguration),
            true
    )

    def subscriptionPattern = Mock(SubscriptionPattern)
    def consumerRebalanceListener = Mock(ConsumerRebalanceListener)

    void "test otel kafka consumer wrapper" () {
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, kafkaTelemetry)

        when:
        micronautConsumer.assignment()

        then:
        1 * consumer.assignment()

        when:
        micronautConsumer.assign(null)

        then:
        1 * consumer.assign(null)

        when:
        micronautConsumer.close()

        then:
        1 * consumer.close()

        when:
        micronautConsumer.close((Duration) null)

        then:
        1 * consumer.close({ CloseOptions closeOptions -> !closeOptions.timeout().isPresent() })

        when:
        micronautConsumer.close(Duration.ofSeconds(1))

        then:
        1 * consumer.close({ CloseOptions closeOptions -> closeOptions.timeout().orElseThrow() == Duration.ofSeconds(1) })

        when:
        micronautConsumer.close((CloseOptions) null)

        then:
        1 * consumer.close(null)

        when:
        micronautConsumer.commitAsync()

        then:
        1 * consumer.commitAsync()

        when:
        micronautConsumer.commitAsync(null, null)

        then:
        1 * consumer.commitAsync(null, null)

        when:
        micronautConsumer.commitAsync(null)

        then:
        1 * consumer.commitAsync(null)

        when:
        micronautConsumer.beginningOffsets(null)

        then:
        1 * consumer.beginningOffsets(null)

        when:
        micronautConsumer.beginningOffsets(null, null)

        then:
        1 * consumer.beginningOffsets(null, null)

        when:
        micronautConsumer.commitSync()

        then:
        1 * consumer.commitSync()

        when:
        micronautConsumer.commitSync((Duration) null)

        then:
        1 * consumer.commitSync(null)

        when:
        micronautConsumer.commitSync(null, null)

        then:
        1 * consumer.commitSync(null, null)

        when:
        micronautConsumer.committed(null, null)

        then:
        1 * consumer.committed(null, null)

        when:
        micronautConsumer.committed(null)

        then:
        1 * consumer.committed(null)

        when:
        micronautConsumer.subscription()

        then:
        1 * consumer.subscription()

        when:
        micronautConsumer.subscribe(null)

        then:
        1 * consumer.subscribe(null)

        when:
        micronautConsumer.subscribe(null, null)

        then:
        1 * consumer.subscribe(null, null)

        when:
        micronautConsumer.subscribe(subscriptionPattern)

        then:
        1 * consumer.subscribe(subscriptionPattern)

        when:
        micronautConsumer.subscribe(subscriptionPattern, consumerRebalanceListener)

        then:
        1 * consumer.subscribe(subscriptionPattern, consumerRebalanceListener)

        when:
        micronautConsumer.seek(null, 1)

        then:
        1 * consumer.seek(null, 1)

        when:
        micronautConsumer.seek(null, null)

        then:
        1 * consumer.seek(null, null)

        when:
        micronautConsumer.position(null, null)

        then:
        1 * consumer.position(null, null)

        when:
        micronautConsumer.position(null)

        then:
        1 * consumer.position(null)

        when:
        micronautConsumer.metrics()

        then:
        1 * consumer.metrics()

        when:
        micronautConsumer.partitionsFor(null)

        then:
        1 * consumer.partitionsFor(null)

        when:
        micronautConsumer.partitionsFor(null, null)

        then:
        1 * consumer.partitionsFor(null, null)

        when:
        micronautConsumer.listTopics(null)

        then:
        1 * consumer.listTopics(null)

        when:
        micronautConsumer.listTopics()

        then:
        1 * consumer.listTopics()

        when:
        micronautConsumer.paused()

        then:
        1 * consumer.paused()

        when:
        micronautConsumer.pause(null)

        then:
        1 * consumer.pause(null)

        when:
        micronautConsumer.resume(null)

        then:
        1 * consumer.resume(null)

        when:
        micronautConsumer.offsetsForTimes(null)

        then:
        1 * consumer.offsetsForTimes(null)

        when:
        micronautConsumer.offsetsForTimes(null, null)

        then:
        1 * consumer.offsetsForTimes(null, null)

        when:
        micronautConsumer.endOffsets(null, null)

        then:
        1 * consumer.endOffsets(null, null)

        when:
        micronautConsumer.endOffsets(null)

        then:
        1 * consumer.endOffsets(null)

        when:
        micronautConsumer.currentLag(null)

        then:
        1 * consumer.currentLag(null)

        when:
        micronautConsumer.groupMetadata()

        then:
        1 * consumer.groupMetadata()

        when:
        micronautConsumer.clientInstanceId(null)

        then:
        1 * consumer.clientInstanceId(null)

        when:
        micronautConsumer.enforceRebalance()

        then:
        1 * consumer.enforceRebalance()

        when:
        micronautConsumer.enforceRebalance(null)

        then:
        1 * consumer.enforceRebalance(null)

        when:
        micronautConsumer.registerMetricForSubscription(null)

        then:
        1 * consumer.registerMetricForSubscription(null)

        when:
        micronautConsumer.unregisterMetricFromSubscription(null)

        then:
        1 * consumer.unregisterMetricFromSubscription(null)

        when:
        micronautConsumer.wakeup()

        then:
        1 * consumer.wakeup()

        when:
        micronautConsumer.seekToBeginning(null)

        then:
        1 * consumer.seekToBeginning(null)

        when:
        micronautConsumer.seekToEnd(null)

        then:
        1 * consumer.seekToEnd(null)

        when:
        micronautConsumer.committed(null)

        then:
        1 * consumer.committed(null)

        when:
        micronautConsumer.committed(null, null)

        then:
        1 * consumer.committed(null, null)

        when:
        micronautConsumer.unsubscribe()

        then:
        1 * consumer.unsubscribe()
    }

    void "traced records activate context from partition and topic iterators and close stale context"() {
        given:
        def processInstrumenter = Mock(Instrumenter)
        def configuration = Mock(KafkaTelemetryConfiguration)
        def kafkaTelemetry = new KafkaTelemetry(
                Mock(OpenTelemetry),
                Mock(Instrumenter),
                processInstrumenter,
                new ArrayList<KafkaTelemetryProducerTracingFilter>(),
                new ArrayList<KafkaTelemetryConsumerTracingFilter>(),
                configuration,
                true
        )
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, kafkaTelemetry)
        def partition = new TopicPartition("topic", 0)
        def firstRecord = new ConsumerRecord<String, String>("topic", 0, 0, "key", "first")
        def secondRecord = new ConsumerRecord<String, String>("topic", 0, 1, "key", "second")
        def nextOffsets = [(partition): new OffsetAndMetadata(2)]
        def records = new ConsumerRecords<String, String>([(partition): [firstRecord, secondRecord]], nextOffsets)
        ContextKey<String> contextKey = ContextKey.named("test-kafka-context")

        configuration.getIncludedTopics() >> Collections.emptyList()
        configuration.getExcludedTopics() >> Collections.emptyList()
        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()
        processInstrumenter.shouldStart(_, _) >> true
        processInstrumenter.start(_, _) >> Context.current().with(contextKey, "active")

        when:
        def tracedRecords = micronautConsumer.poll(Duration.ZERO)
        def partitionIterator = tracedRecords.records(partition).iterator()
        def partitionRecord = partitionIterator.next()

        then: 'the traced records keep the next offsets of the polled records'
        tracedRecords.nextOffsets() == nextOffsets
        partitionRecord == firstRecord
        Context.current().get(contextKey) == "active"

        when:
        tracedRecords.iterator()

        then:
        Context.current().get(contextKey) == null
        1 * processInstrumenter.end(_, _, null, null)

        when:
        def topicIterator = tracedRecords.records("topic").iterator()
        def topicRecord = topicIterator.next()

        then:
        topicRecord == firstRecord
        Context.current().get(contextKey) == "active"

        when:
        topicIterator.next()

        then:
        Context.current().get(contextKey) == "active"
        1 * processInstrumenter.end(_, _, null, null)

        when:
        boolean hasNext = topicIterator.hasNext()

        then:
        !hasNext
        Context.current().get(contextKey) == null
        1 * processInstrumenter.end(_, _, null, null)

        when:
        def listIterator = tracedRecords.records(partition).listIterator()
        def listRecord = listIterator.next()

        then:
        listRecord == firstRecord
        Context.current().get(contextKey) == "active"

        when:
        int nextIndex = listIterator.nextIndex()
        int previousIndex = listIterator.previousIndex()

        then:
        nextIndex == 1
        previousIndex == 0
        Context.current().get(contextKey) == "active"

        when:
        def previousRecord = listIterator.previous()

        then:
        previousRecord == firstRecord
        Context.current().get(contextKey) == "active"
        1 * processInstrumenter.end(_, _, null, null)

        when:
        boolean hasPrevious = listIterator.hasPrevious()

        then:
        !hasPrevious
        Context.current().get(contextKey) == null
        1 * processInstrumenter.end(_, _, null, null)

        when:
        tracedRecords.records(partition).listIterator().remove()

        then:
        thrown(UnsupportedOperationException)

        when:
        tracedRecords.records(partition).listIterator().set(firstRecord)

        then:
        thrown(UnsupportedOperationException)

        when:
        tracedRecords.records(partition).listIterator().add(firstRecord)

        then:
        thrown(UnsupportedOperationException)
    }

    void "traced records activate context from partition indexed access"() {
        given:
        def processInstrumenter = Mock(Instrumenter)
        def configuration = Mock(KafkaTelemetryConfiguration)
        def kafkaTelemetry = new KafkaTelemetry(
                Mock(OpenTelemetry),
                Mock(Instrumenter),
                processInstrumenter,
                new ArrayList<KafkaTelemetryProducerTracingFilter>(),
                new ArrayList<KafkaTelemetryConsumerTracingFilter>(),
                configuration,
                true
        )
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, kafkaTelemetry)
        def partition = new TopicPartition("topic", 0)
        def firstRecord = new ConsumerRecord<String, String>("topic", 0, 0, "key", "first")
        def secondRecord = new ConsumerRecord<String, String>("topic", 0, 1, "key", "second")
        def records = new ConsumerRecords<String, String>([(partition): [firstRecord, secondRecord]], [:])
        ContextKey<String> contextKey = ContextKey.named("test-kafka-index-context")

        configuration.getIncludedTopics() >> Collections.emptyList()
        configuration.getExcludedTopics() >> Collections.emptyList()
        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()
        processInstrumenter.shouldStart(_, _) >> true
        processInstrumenter.start(_, _) >> Context.current().with(contextKey, "active")

        when:
        def tracedRecords = micronautConsumer.poll(Duration.ZERO)
        def firstIndexedRecord = tracedRecords.records(partition).get(0)

        then:
        firstIndexedRecord == firstRecord
        Context.current().get(contextKey) == "active"

        when:
        def secondIndexedRecord = tracedRecords.records(partition).get(1)

        then:
        secondIndexedRecord == secondRecord
        Context.current().get(contextKey) == "active"
        1 * processInstrumenter.end(_, _, null, null)

        when:
        micronautConsumer.commitSync()

        then:
        Context.current().get(contextKey) == null
        1 * processInstrumenter.end(_, _, null, null)
        1 * consumer.commitSync()
    }

    void "repeated indexed access to the active record does not restart its process span"() {
        given:
        def processInstrumenter = Mock(Instrumenter)
        def configuration = Mock(KafkaTelemetryConfiguration)
        def kafkaTelemetry = new KafkaTelemetry(
                Mock(OpenTelemetry),
                Mock(Instrumenter),
                processInstrumenter,
                new ArrayList<KafkaTelemetryProducerTracingFilter>(),
                new ArrayList<KafkaTelemetryConsumerTracingFilter>(),
                configuration,
                true
        )
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, kafkaTelemetry)
        def partition = new TopicPartition("topic", 0)
        def firstRecord = new ConsumerRecord<String, String>("topic", 0, 0, "key", "first")
        def secondRecord = new ConsumerRecord<String, String>("topic", 0, 1, "key", "second")
        def records = new ConsumerRecords<String, String>([(partition): [firstRecord, secondRecord]], [:])
        ContextKey<String> contextKey = ContextKey.named("test-kafka-repeated-index-context")

        configuration.getIncludedTopics() >> Collections.emptyList()
        configuration.getExcludedTopics() >> Collections.emptyList()
        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()
        processInstrumenter.shouldStart(_, _) >> true

        when:
        def tracedRecords = micronautConsumer.poll(Duration.ZERO)
        def partitionRecords = tracedRecords.records(partition)
        def first = partitionRecords.get(0)
        def again = partitionRecords.get(0)
        def viaNewList = tracedRecords.records(partition).get(0)

        then:
        first.is(firstRecord)
        again.is(firstRecord)
        viaNewList.is(firstRecord)
        Context.current().get(contextKey) == "first"
        PropagatedContext.find().flatMap { it.find(OpenTelemetryPropagationContext) }
                .map { it.context().get(contextKey) }.orElse(null) == "first"
        1 * processInstrumenter.start(_, _) >> Context.current().with(contextKey, "first")
        0 * processInstrumenter.end(_, _, _, _)

        when:
        def second = partitionRecords.get(1)

        then:
        second.is(secondRecord)
        Context.current().get(contextKey) == "second"
        1 * processInstrumenter.end(_, _, null, null)
        1 * processInstrumenter.start(_, _) >> Context.current().with(contextKey, "second")

        when:
        micronautConsumer.commitSync()

        then:
        Context.current().get(contextKey) == null
        PropagatedContext.find().flatMap { it.find(OpenTelemetryPropagationContext) }
                .map { it.context().get(contextKey) }.orElse(null) == null
        1 * processInstrumenter.end(_, _, null, null)
        1 * consumer.commitSync()
    }

    void "record context is activated without PropagatedContext scope in scoped-value mode"() {
        given:
        PropagatedContextConfiguration.set(PropagatedContextConfiguration.Mode.SCOPED_VALUE)
        def processInstrumenter = Mock(Instrumenter)
        def configuration = Mock(KafkaTelemetryConfiguration)
        def kafkaTelemetry = new KafkaTelemetry(
                Mock(OpenTelemetry),
                Mock(Instrumenter),
                processInstrumenter,
                new ArrayList<KafkaTelemetryProducerTracingFilter>(),
                new ArrayList<KafkaTelemetryConsumerTracingFilter>(),
                configuration,
                true
        )
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, kafkaTelemetry)
        def partition = new TopicPartition("topic", 0)
        def record = new ConsumerRecord<String, String>("topic", 0, 0, "key", "value")
        def records = new ConsumerRecords<String, String>([(partition): [record]], [:])
        ContextKey<String> contextKey = ContextKey.named("test-kafka-scoped-value-context")

        configuration.getIncludedTopics() >> Collections.emptyList()
        configuration.getExcludedTopics() >> Collections.emptyList()
        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()
        processInstrumenter.shouldStart(_, _) >> true
        processInstrumenter.start(_, _) >> Context.current().with(contextKey, "active")

        when:
        def iterator = micronautConsumer.poll(Duration.ZERO).iterator()
        def first = iterator.next()

        then:
        first.is(record)
        Context.current().get(contextKey) == "active"

        when:
        boolean hasNext = iterator.hasNext()

        then:
        !hasNext
        Context.current().get(contextKey) == null
        1 * processInstrumenter.end(_, _, null, null)

        cleanup:
        PropagatedContextConfiguration.reset()
    }

    void "next record dispatch closes context left active by failed listener"() {
        given:
        def processInstrumenter = Mock(Instrumenter)
        def configuration = Mock(KafkaTelemetryConfiguration)
        def kafkaTelemetry = new KafkaTelemetry(
                Mock(OpenTelemetry),
                Mock(Instrumenter),
                processInstrumenter,
                new ArrayList<KafkaTelemetryProducerTracingFilter>(),
                new ArrayList<KafkaTelemetryConsumerTracingFilter>(),
                configuration,
                true
        )
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, kafkaTelemetry)
        def partition = new TopicPartition("topic", 0)
        def firstRecord = new ConsumerRecord<String, String>("topic", 0, 0, "key", "first")
        def secondRecord = new ConsumerRecord<String, String>("topic", 0, 1, "key", "second")
        def records = new ConsumerRecords<String, String>([(partition): [firstRecord, secondRecord]], [:])
        ContextKey<String> contextKey = ContextKey.named("test-kafka-listener-failure-context")
        def observedContexts = []

        configuration.getIncludedTopics() >> Collections.emptyList()
        configuration.getExcludedTopics() >> Collections.emptyList()
        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()
        processInstrumenter.shouldStart(_, _) >> true
        processInstrumenter.start(_, _) >>> [
                Context.current().with(contextKey, "first"),
                Context.current().with(contextKey, "second")
        ]

        when:
        def tracedRecords = micronautConsumer.poll(Duration.ZERO)
        def iterator = tracedRecords.iterator()
        ConsumerRecord<String, String> firstDispatched
        ConsumerRecord<String, String> secondDispatched
        try {
            firstDispatched = iterator.next()
            observedContexts << Context.current().get(contextKey)
            throw new IllegalStateException("listener failure")
        } catch (IllegalStateException ignored) {
            // Continue dispatching the next record, as a listener container can after a handled failure.
        }
        secondDispatched = iterator.next()
        observedContexts << Context.current().get(contextKey)
        boolean exhausted = !iterator.hasNext()

        then:
        firstDispatched == firstRecord
        secondDispatched == secondRecord
        observedContexts == ["first", "second"]
        exhausted
        Context.current().get(contextKey) == null
        2 * processInstrumenter.end(_, _, null, null)
    }

    void "wakeup from another thread does not close active record context"() {
        given:
        def processInstrumenter = Mock(Instrumenter)
        def configuration = Mock(KafkaTelemetryConfiguration)
        def kafkaTelemetry = new KafkaTelemetry(
                Mock(OpenTelemetry),
                Mock(Instrumenter),
                processInstrumenter,
                new ArrayList<KafkaTelemetryProducerTracingFilter>(),
                new ArrayList<KafkaTelemetryConsumerTracingFilter>(),
                configuration,
                true
        )
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, kafkaTelemetry)
        def partition = new TopicPartition("topic", 0)
        def record = new ConsumerRecord<String, String>("topic", 0, 0, "key", "value")
        def records = new ConsumerRecords<String, String>([(partition): [record]], [:])
        ContextKey<String> contextKey = ContextKey.named("test-kafka-wakeup-context")

        configuration.getIncludedTopics() >> Collections.emptyList()
        configuration.getExcludedTopics() >> Collections.emptyList()
        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()
        processInstrumenter.shouldStart(_, _) >> true
        processInstrumenter.start(_, _) >> Context.current().with(contextKey, "active")

        when:
        def tracedRecords = micronautConsumer.poll(Duration.ZERO)
        def dispatchedRecord = tracedRecords.iterator().next()

        then:
        dispatchedRecord == record
        Context.current().get(contextKey) == "active"

        when:
        def wakeupThread = Thread.start {
            micronautConsumer.wakeup()
        }
        wakeupThread.join()

        then:
        Context.current().get(contextKey) == "active"
        1 * consumer.wakeup()
        0 * processInstrumenter.end(_, _, null, null)

        when:
        micronautConsumer.commitSync()

        then:
        Context.current().get(contextKey) == null
        1 * processInstrumenter.end(_, _, null, null)
        1 * consumer.commitSync()
    }

    void "poll returns original records when no records should be traced"() {
        given:
        def configuration = Mock(KafkaTelemetryConfiguration)
        def kafkaTelemetry = new KafkaTelemetry(
                Mock(OpenTelemetry),
                Mock(Instrumenter),
                Mock(Instrumenter),
                new ArrayList<KafkaTelemetryProducerTracingFilter>(),
                new ArrayList<KafkaTelemetryConsumerTracingFilter>(),
                configuration,
                true
        )
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, kafkaTelemetry)
        def partition = new TopicPartition("topic", 0)
        def records = new ConsumerRecords<String, String>([(partition): [new ConsumerRecord<String, String>("topic", 0, 0, "key", "value")]], [:])

        configuration.getIncludedTopics() >> Collections.emptyList()
        configuration.getExcludedTopics() >> ["topic"]
        consumer.poll(Duration.ZERO) >> records

        expect:
        micronautConsumer.poll(Duration.ZERO).is(records)
    }

    void "group metadata is read once on the polling thread, not for every record"() {
        given:
        def processInstrumenter = Mock(Instrumenter)
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, telemetry(processInstrumenter))
        def partition = new TopicPartition("topic", 0)
        def records = new ConsumerRecords<String, String>([(partition): [
                new ConsumerRecord<String, String>("topic", 0, 0, "key", "first"),
                new ConsumerRecord<String, String>("topic", 0, 1, "key", "second")]], [:])
        processInstrumenter.shouldStart(_, _) >> true
        processInstrumenter.start(_, _) >> Context.current()

        when:
        def tracedRecords = micronautConsumer.poll(Duration.ZERO)

        then:
        1 * consumer.poll(Duration.ZERO) >> records
        1 * consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        1 * consumer.metrics() >> Collections.emptyMap()

        when:
        def worker = Thread.start {
            for (def ignored : tracedRecords) {
            }
        }
        worker.join()

        then:
        0 * consumer.groupMetadata()
        0 * consumer.metrics()
        2 * processInstrumenter.end(_, _, null, null)
    }

    void "a record read by index on a pooled worker does not leave its context current for the next task"() {
        given:
        def processInstrumenter = Mock(Instrumenter)
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, telemetry(processInstrumenter))
        def partition = new TopicPartition("topic", 0)
        def record = new ConsumerRecord<String, String>("topic", 0, 0, "key", "value")
        def records = new ConsumerRecords<String, String>([(partition): [record]], [:])
        ContextKey<String> contextKey = ContextKey.named("test-kafka-handoff-context")
        def recordContext = Context.root().with(contextKey, "active")
        def ended = new AtomicInteger()
        def started = new AtomicInteger()
        def worker = Executors.newSingleThreadExecutor()

        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()
        processInstrumenter.shouldStart(_, _) >> true
        processInstrumenter.start(_, _) >> { started.incrementAndGet(); recordContext }
        processInstrumenter.end(_, _, null, null) >> { ended.incrementAndGet() }

        when:
        def tracedRecords = micronautConsumer.poll(Duration.ZERO)
        def processed = worker.submit({
            def partitionRecords = tracedRecords.records(partition)
            def first = partitionRecords.get(0)
            def again = partitionRecords.get(0)
            [first.is(record) && again.is(record), Context.current().get(contextKey)]
        } as Callable).get(10, TimeUnit.SECONDS)
        // an unrelated task on the same pooled thread, without any other call to the consumer
        def nextTaskContext = worker.submit({ Context.current().get(contextKey) } as Callable).get(10, TimeUnit.SECONDS)
        def endedBeforePoll = ended.get()
        micronautConsumer.poll(Duration.ZERO)

        then:
        processed == [true, null]
        nextTaskContext == null
        started.get() == 1
        endedBeforePoll == 0
        ended.get() == 1
        Context.current().get(contextKey) == null

        cleanup:
        worker?.shutdownNow()
    }

    void "a record read by index on a worker ends its process span when the consumer closes"() {
        given:
        def processInstrumenter = Mock(Instrumenter)
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, telemetry(processInstrumenter))
        def partition = new TopicPartition("topic", 0)
        def records = new ConsumerRecords<String, String>([(partition): [new ConsumerRecord<String, String>("topic", 0, 0, "key", "value")]], [:])

        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()
        processInstrumenter.shouldStart(_, _) >> true
        processInstrumenter.start(_, _) >> Context.root()

        when:
        def tracedRecords = micronautConsumer.poll(Duration.ZERO)
        Thread.start { tracedRecords.records(partition).get(0) }.join()
        micronautConsumer.close()

        then:
        1 * processInstrumenter.end(_, _, null, null)
        1 * consumer.close()
    }

    void "a worker that iterates a sublist to its end does not leave the last record current for the next task"() {
        given:
        def processInstrumenter = Mock(Instrumenter)
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, telemetry(processInstrumenter))
        def partition = new TopicPartition("topic", 0)
        def recordA = new ConsumerRecord<String, String>("topic", 0, 0, "a", "value")
        def recordB = new ConsumerRecord<String, String>("topic", 0, 1, "b", "value")
        def recordC = new ConsumerRecord<String, String>("topic", 0, 2, "c", "value")
        def records = new ConsumerRecords<String, String>([(partition): [recordA, recordB, recordC]], [:])
        ContextKey<String> contextKey = ContextKey.named("test-kafka-sublist-context")
        def ended = new AtomicInteger()
        def worker = Executors.newSingleThreadExecutor()

        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()
        processInstrumenter.shouldStart(_, _) >> true
        processInstrumenter.start(_, _) >> { Context parent, request -> Context.root().with(contextKey, request.record.key()) }
        processInstrumenter.end(_, _, null, null) >> { ended.incrementAndGet() }

        when:
        def tracedRecords = micronautConsumer.poll(Duration.ZERO)
        def seen = worker.submit({
            List<String> current = []
            for (def record : tracedRecords.records(partition).subList(0, 2)) {
                current << Context.current().get(contextKey)
            }
            current
        } as Callable).get(10, TimeUnit.SECONDS)
        // an unrelated task on the same pooled thread
        def nextTaskContext = worker.submit({ Context.current().get(contextKey) } as Callable).get(10, TimeUnit.SECONDS)

        then: 'each record was current while processed, and the worker recovered its context at the end of the sublist'
        seen == ["a", "b"]
        nextTaskContext == null
        ended.get() == 2

        cleanup:
        worker?.shutdownNow()
    }

    void "a worker that switches from iterating to indexed access no longer sees the iterated record's context"() {
        given:
        def processInstrumenter = Mock(Instrumenter)
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, telemetry(processInstrumenter))
        def partition = new TopicPartition("topic", 0)
        def recordA = new ConsumerRecord<String, String>("topic", 0, 0, "a", "value")
        def recordB = new ConsumerRecord<String, String>("topic", 0, 1, "b", "value")
        def records = new ConsumerRecords<String, String>([(partition): [recordA, recordB]], [:])
        ContextKey<String> contextKey = ContextKey.named("test-kafka-switch-context")
        def ended = new AtomicInteger()
        def worker = Executors.newSingleThreadExecutor()

        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()
        processInstrumenter.shouldStart(_, _) >> true
        processInstrumenter.start(_, _) >> { Context parent, request -> Context.root().with(contextKey, request.record.key()) }
        processInstrumenter.end(_, _, null, null) >> { ended.incrementAndGet() }

        when:
        def tracedRecords = micronautConsumer.poll(Duration.ZERO)
        def seen = worker.submit({
            def iterated = tracedRecords.iterator().next()
            def whileIterating = Context.current().get(contextKey)
            def indexed = tracedRecords.records(partition).get(1)
            [iterated.is(recordA), whileIterating, indexed.is(recordB), Context.current().get(contextKey), ended.get()]
        } as Callable).get(10, TimeUnit.SECONDS)

        then: 'record A ended at the switch, and record B is not current on the worker'
        seen == [true, "a", true, null, 1]

        cleanup:
        worker?.shutdownNow()
    }

    void "a worker that reads the record it iterated by index keeps that record's process span"() {
        given:
        def processInstrumenter = Mock(Instrumenter)
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, telemetry(processInstrumenter))
        def partition = new TopicPartition("topic", 0)
        def recordA = new ConsumerRecord<String, String>("topic", 0, 0, "a", "value")
        def records = new ConsumerRecords<String, String>([(partition): [recordA]], [:])
        ContextKey<String> contextKey = ContextKey.named("test-kafka-same-record-context")
        def started = new AtomicInteger()
        def ended = new AtomicInteger()
        def worker = Executors.newSingleThreadExecutor()

        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()
        processInstrumenter.shouldStart(_, _) >> true
        processInstrumenter.start(_, _) >> { Context parent, request ->
            started.incrementAndGet()
            Context.root().with(contextKey, request.record.key())
        }
        processInstrumenter.end(_, _, null, null) >> { ended.incrementAndGet() }

        when:
        def tracedRecords = micronautConsumer.poll(Duration.ZERO)
        def seen = worker.submit({
            def iterator = tracedRecords.iterator()
            def iterated = iterator.next()
            def indexed = tracedRecords.records(partition).get(0)
            def afterLookup = [iterated.is(recordA), indexed.is(recordA), Context.current().get(contextKey), started.get(), ended.get()]
            iterator.hasNext()
            afterLookup + [Context.current().get(contextKey), started.get(), ended.get()]
        } as Callable).get(10, TimeUnit.SECONDS)

        then: 'the indexed read neither ends the iterated span nor starts another one'
        seen == [true, true, "a", 1, 0, null, 1, 1]

        cleanup:
        worker?.shutdownNow()
    }

    void "a worker that reads another record by index inside its own scope keeps that scope and recovers its context"() {
        given:
        def processInstrumenter = Mock(Instrumenter)
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, telemetry(processInstrumenter))
        def first = new TopicPartition("topic", 0)
        def second = new TopicPartition("topic", 1)
        def records = new ConsumerRecords<String, String>([
                (first): [new ConsumerRecord<String, String>("topic", 0, 0, "a", "value")],
                (second): [new ConsumerRecord<String, String>("topic", 1, 0, "b", "value")]], [:])
        ContextKey<String> contextKey = ContextKey.named("test-kafka-child-scope-record-context")
        ContextKey<String> childKey = ContextKey.named("test-kafka-child-scope-child-context")
        ContextKey<String> workerKey = ContextKey.named("test-kafka-child-scope-worker-context")
        def ended = new AtomicInteger()
        def worker = Executors.newSingleThreadExecutor()

        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()
        processInstrumenter.shouldStart(_, _) >> true
        processInstrumenter.start(_, _) >> { Context parent, request -> Context.root().with(contextKey, request.record.key()) }
        processInstrumenter.end(_, _, null, null) >> { ended.incrementAndGet() }

        when:
        def tracedRecords = micronautConsumer.poll(Duration.ZERO)
        def seen = worker.submit({
            def workerScope = Context.root().with(workerKey, "worker").makeCurrent()
            try {
                def iterator = tracedRecords.records(first).iterator()
                iterator.next()
                def childScope = Context.current().with(childKey, "child").makeCurrent()
                tracedRecords.records(second).get(0)
                def inChild = [Context.current().get(childKey), Context.current().get(contextKey), ended.get()]
                childScope.close()
                def afterChild = [Context.current().get(childKey), Context.current().get(contextKey), ended.get()]
                iterator.hasNext()
                def afterIterator = [Context.current().get(contextKey), Context.current().get(workerKey), ended.get()]
                [inChild, afterChild, afterIterator]
            } finally {
                workerScope.close()
            }
        } as Callable).get(10, TimeUnit.SECONDS)

        then: 'the child scope survives the lookup, and record A ends at the end of its iterator'
        seen[0] == ["child", "a", 0]
        seen[1] == [null, "a", 0]
        seen[2] == [null, "worker", 1]

        when: 'the next poll ends the record read by index'
        micronautConsumer.poll(Duration.ZERO)

        then:
        ended.get() == 2

        cleanup:
        worker?.shutdownNow()
    }

    void "a record read by index inside the child scope of another record is traced from its own headers"() {
        given:
        def exporter = InMemorySpanExporter.create()
        def openTelemetry = OpenTelemetrySdk.builder()
                .setTracerProvider(SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(exporter)).build())
                .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance()))
                .build()
        def configuration = Mock(KafkaTelemetryConfiguration)
        configuration.getIncludedTopics() >> Collections.emptyList()
        configuration.getExcludedTopics() >> Collections.emptyList()
        configuration.getCapturedHeaders() >> Collections.emptySet()
        def telemetry = new KafkaTelemetryBuilder(openTelemetry, configuration, [], []).build()
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, telemetry)
        def first = new TopicPartition("topic", 0)
        def second = new TopicPartition("topic", 1)
        String traceA = "0af7651916cd43dd8448eb211c80319c"
        String traceB = "4bf92f3577b34da6a3ce929d0e0e4736"
        def recordA = new ConsumerRecord<String, String>("topic", 0, 0, "a", "value")
        recordA.headers().add("traceparent", "00-${traceA}-b7ad6b7169203331-01".toString().bytes)
        def recordB = new ConsumerRecord<String, String>("topic", 1, 0, "b", "value")
        recordB.headers().add("traceparent", "00-${traceB}-00f067aa0ba902b7-01".toString().bytes)
        def records = new ConsumerRecords<String, String>([(first): [recordA], (second): [recordB]], [:])
        def worker = Executors.newSingleThreadExecutor()

        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()

        when: 'a worker processing A reads B by index inside a child span of A'
        def tracedRecords = micronautConsumer.poll(Duration.ZERO)
        worker.submit({
            def iterator = tracedRecords.records(first).iterator()
            iterator.next()
            def child = openTelemetry.getTracer("test").spanBuilder("child").startSpan()
            def childScope = child.makeCurrent()
            try {
                tracedRecords.records(second).get(0)
            } finally {
                childScope.close()
                child.end()
            }
            iterator.hasNext()
        } as Callable).get(10, TimeUnit.SECONDS)
        micronautConsumer.poll(Duration.ZERO)

        then: 'B has its own process span, in the trace of its headers'
        def process = exporter.finishedSpanItems.findAll { it.kind == SpanKind.CONSUMER }
        process*.traceId.toSet() == [traceA, traceB] as Set
        process.find { it.traceId == traceB }.parentSpanContext.spanId == "00f067aa0ba902b7"

        cleanup:
        worker?.shutdownNow()
    }

    void "a record read by index on a worker after the consumer closed starts no process span"() {
        given:
        def processInstrumenter = Mock(Instrumenter)
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, telemetry(processInstrumenter))
        def partition = new TopicPartition("topic", 0)
        def records = new ConsumerRecords<String, String>([(partition): [new ConsumerRecord<String, String>("topic", 0, 0, "key", "value")]], [:])

        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()
        processInstrumenter.shouldStart(_, _) >> true

        when: 'the worker reads the record after the final drain'
        def tracedRecords = micronautConsumer.poll(Duration.ZERO)
        micronautConsumer.close()
        Thread.start { tracedRecords.records(partition).get(0) }.join()

        then:
        0 * processInstrumenter.start(_, _)
        0 * processInstrumenter.end(*_)
    }

    void "commit inside a nested Micronaut scope that only adds a non-tracing element leaves the record context open"() {
        given:
        def processInstrumenter = Mock(Instrumenter)
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, telemetry(processInstrumenter))
        def partition = new TopicPartition("topic", 0)
        def records = new ConsumerRecords<String, String>([(partition): [new ConsumerRecord<String, String>("topic", 0, 0, "key", "value")]], [:])
        ContextKey<String> contextKey = ContextKey.named("test-kafka-commit-nested-micronaut-context")
        def marker = new MarkerElement()

        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()
        processInstrumenter.shouldStart(_, _) >> true
        processInstrumenter.start(_, _) >> Context.root().with(contextKey, "active")

        when:
        def iterator = micronautConsumer.poll(Duration.ZERO).iterator()
        iterator.next()
        def nested = PropagatedContext.get().plus(marker).propagate()
        micronautConsumer.commitSync()

        then:
        1 * consumer.commitSync()
        0 * processInstrumenter.end(_, _, _, _)
        Context.current().get(contextKey) == "active"
        PropagatedContext.find().flatMap { it.find(MarkerElement) }.orElse(null).is(marker)

        when:
        nested.close()
        iterator.hasNext()

        then:
        1 * processInstrumenter.end(_, _, null, null)
        Context.current().get(contextKey) == null
        !PropagatedContext.find().isPresent()
    }

    static final class MarkerElement implements PropagatedContextElement {
    }

    void "commit inside a listener child span leaves the record context to the next processing boundary"() {
        given:
        def processInstrumenter = Mock(Instrumenter)
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, telemetry(processInstrumenter))
        def partition = new TopicPartition("topic", 0)
        def records = new ConsumerRecords<String, String>([(partition): [new ConsumerRecord<String, String>("topic", 0, 0, "key", "value")]], [:])
        ContextKey<String> contextKey = ContextKey.named("test-kafka-commit-record-context")
        ContextKey<String> childKey = ContextKey.named("test-kafka-commit-child-context")

        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()
        processInstrumenter.shouldStart(_, _) >> true
        processInstrumenter.start(_, _) >> Context.root().with(contextKey, "active")

        when:
        def iterator = micronautConsumer.poll(Duration.ZERO).iterator()
        iterator.next()
        def childScope = Context.current().with(childKey, "child").makeCurrent()
        micronautConsumer.commitSync()

        then:
        1 * consumer.commitSync()
        0 * processInstrumenter.end(_, _, null, null)
        Context.current().get(childKey) == "child"

        when:
        childScope.close()

        then:
        Context.current().get(contextKey) == "active"
        Context.current().get(childKey) == null

        when:
        iterator.hasNext()

        then:
        1 * processInstrumenter.end(_, _, null, null)
        Context.current().get(contextKey) == null
    }

    void "an exhausted iterator does not close the record of another partition's iterator"() {
        given:
        def processInstrumenter = Mock(Instrumenter)
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, telemetry(processInstrumenter))
        def first = new TopicPartition("topic", 0)
        def second = new TopicPartition("topic", 1)
        def records = new ConsumerRecords<String, String>([
                (first): [new ConsumerRecord<String, String>("topic", 0, 0, "key", "first")],
                (second): [new ConsumerRecord<String, String>("topic", 1, 0, "key", "second")]], [:])
        ContextKey<String> contextKey = ContextKey.named("test-kafka-exhausted-context")

        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()
        processInstrumenter.shouldStart(_, _) >> true
        processInstrumenter.start(_, _) >> Context.root().with(contextKey, "active")

        when:
        def tracedRecords = micronautConsumer.poll(Duration.ZERO)
        def firstIterator = tracedRecords.records(first).iterator()
        firstIterator.next()
        def firstHasNext = firstIterator.hasNext()

        then:
        !firstHasNext
        1 * processInstrumenter.end(_, _, null, null)

        when:
        def secondIterator = tracedRecords.records(second).iterator()
        secondIterator.next()
        def probe = firstIterator.hasNext()

        then:
        !probe
        0 * processInstrumenter.end(_, _, null, null)
        Context.current().get(contextKey) == "active"

        when:
        secondIterator.hasNext()

        then:
        1 * processInstrumenter.end(_, _, null, null)
        Context.current().get(contextKey) == null
    }

    private KafkaTelemetry telemetry(Instrumenter processInstrumenter) {
        def configuration = Mock(KafkaTelemetryConfiguration)
        configuration.getIncludedTopics() >> Collections.emptyList()
        configuration.getExcludedTopics() >> Collections.emptyList()
        new KafkaTelemetry(
                Mock(OpenTelemetry),
                Mock(Instrumenter),
                processInstrumenter,
                new ArrayList<KafkaTelemetryProducerTracingFilter>(),
                new ArrayList<KafkaTelemetryConsumerTracingFilter>(),
                configuration,
                true
        )
    }
}
