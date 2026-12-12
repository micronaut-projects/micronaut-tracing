package io.micronaut.tracing.opentelemetry.instrument.kafka

import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.core.propagation.PropagatedContextConfiguration
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext
import io.opentelemetry.api.OpenTelemetry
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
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

    void "records handed off to a worker thread keep their context on each thread"() {
        given:
        def processInstrumenter = Mock(Instrumenter)
        def micronautConsumer = new MicronautOtelKafkaConsumer(consumer, telemetry(processInstrumenter))
        def partition = new TopicPartition("topic", 0)
        def record = new ConsumerRecord<String, String>("topic", 0, 0, "key", "value")
        def records = new ConsumerRecords<String, String>([(partition): [record]], [:])
        ContextKey<String> contextKey = ContextKey.named("test-kafka-handoff-context")
        def recordContext = Context.root().with(contextKey, "active")
        def ended = new AtomicInteger()
        def workerProcessing = new CountDownLatch(1)
        def polledAgain = new CountDownLatch(1)
        def workerContexts = new CopyOnWriteArrayList<String>()

        consumer.poll(Duration.ZERO) >> records
        consumer.groupMetadata() >> new ConsumerGroupMetadata("group")
        consumer.metrics() >> Collections.emptyMap()
        processInstrumenter.shouldStart(_, _) >> true
        processInstrumenter.start(_, _) >> recordContext
        processInstrumenter.end(_, _, null, null) >> { ended.incrementAndGet() }

        when:
        def tracedRecords = micronautConsumer.poll(Duration.ZERO)
        def worker = Thread.start {
            def partitionRecords = tracedRecords.records(partition)
            partitionRecords.get(0)
            workerContexts << Context.current().get(contextKey)
            workerProcessing.countDown()
            polledAgain.await(10, TimeUnit.SECONDS)
            workerContexts << Context.current().get(contextKey)
            // the worker reaches the end of its records
            partitionRecords.iterator().hasNext()
            workerContexts << Context.current().get(contextKey)
        }
        workerProcessing.await(10, TimeUnit.SECONDS)
        micronautConsumer.poll(Duration.ZERO)
        def pollingThreadContext = Context.current().get(contextKey)
        def endedAfterPoll = ended.get()
        polledAgain.countDown()
        worker.join()

        then:
        pollingThreadContext == null
        endedAfterPoll == 0
        workerContexts == ["active", "active", null]
        ended.get() == 1
        Context.current().get(contextKey) == null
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
