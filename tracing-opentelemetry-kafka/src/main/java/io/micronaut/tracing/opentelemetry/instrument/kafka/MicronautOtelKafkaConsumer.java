/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.tracing.opentelemetry.instrument.kafka;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.core.propagation.PropagatedContextConfiguration;
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.instrumentation.kafkaclients.common.v0_11.internal.KafkaUtil;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerGroupMetadata;
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.CloseOptions;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.consumer.OffsetAndTimestamp;
import org.apache.kafka.clients.consumer.OffsetCommitCallback;
import org.apache.kafka.clients.consumer.SubscriptionPattern;
import org.apache.kafka.common.Metric;
import org.apache.kafka.common.MetricName;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.Uuid;
import org.apache.kafka.common.metrics.KafkaMetric;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Consumer wrapper for Open Telemetry instrumentation purposes.
 *
 * @param <K> key class
 * @param <V> value class
 *
 * */
@Internal
final class MicronautOtelKafkaConsumer<K extends @Nullable Object, V extends @Nullable Object> implements Consumer<K, V> {

    private final Consumer<K, V> consumer;
    private final KafkaTelemetry kafkaTelemetry;
    /**
     * The record context activated by each thread. Records can be handed off to worker threads, and a scope must
     * be closed on the thread that opened it, so every thread only ever closes its own record context.
     */
    private final ThreadLocal<ActiveRecordContext> activeRecordContext = new ThreadLocal<>();
    /**
     * The process spans of records read by index on a thread other than the polling thread. Nothing tells this
     * wrapper when such a thread is done with the record, so their context is never made current there (it would
     * leak into the next task of a pooled thread): the spans end at the next poll or when the consumer closes.
     */
    private final Map<ConsumerRecord<?, ?>, KafkaTelemetry.ConsumerRecordContext> detachedRecordContexts =
        Collections.synchronizedMap(new IdentityHashMap<>());
    /**
     * Whether the consumer is closed, guarded by the lock of {@link #detachedRecordContexts}: a record read by index
     * on another thread after the final drain starts no process span, which nothing would end.
     */
    private boolean closed;

    public MicronautOtelKafkaConsumer(Consumer<K, V> consumer, KafkaTelemetry kafkaTelemetry) {
        this.consumer = consumer;
        this.kafkaTelemetry = kafkaTelemetry;
    }

    @Override
    public Set<TopicPartition> assignment() {
        return withInactiveContext(consumer::assignment);
    }

    @Override
    public Set<String> subscription() {
        return withInactiveContext(consumer::subscription);
    }

    @Override
    public void subscribe(Collection<String> collection) {
        runWithInactiveContext(() -> consumer.subscribe(collection));
    }

    @Override
    public void subscribe(Collection<String> collection, ConsumerRebalanceListener consumerRebalanceListener) {
        runWithInactiveContext(() -> consumer.subscribe(collection, consumerRebalanceListener));
    }

    @Override
    public void assign(Collection<TopicPartition> collection) {
        runWithInactiveContext(() -> consumer.assign(collection));
    }

    @Override
    public void subscribe(Pattern pattern, ConsumerRebalanceListener consumerRebalanceListener) {
        runWithInactiveContext(() -> consumer.subscribe(pattern, consumerRebalanceListener));
    }

    @Override
    public void subscribe(Pattern pattern) {
        runWithInactiveContext(() -> consumer.subscribe(pattern));
    }

    @Override
    public void subscribe(SubscriptionPattern subscriptionPattern, ConsumerRebalanceListener consumerRebalanceListener) {
        runWithInactiveContext(() -> consumer.subscribe(subscriptionPattern, consumerRebalanceListener));
    }

    @Override
    public void subscribe(SubscriptionPattern subscriptionPattern) {
        runWithInactiveContext(() -> consumer.subscribe(subscriptionPattern));
    }

    @Override
    public void unsubscribe() {
        runWithInactiveContext(consumer::unsubscribe);
    }

    @Override
    public ConsumerRecords<K, V> poll(Duration duration) {
        // a poll is a processing boundary: the listener of the previous records has returned
        closeActiveRecordContext();
        endDetachedRecordContexts(false);
        return traceConsumerRecords(consumer.poll(duration));
    }

    private ConsumerRecords<K, V> traceConsumerRecords(ConsumerRecords<K, V> consumerRecords) {
        if (consumerRecords == null || consumerRecords.isEmpty()) {
            return consumerRecords;
        }
        Map<TopicPartition, List<ConsumerRecord<K, V>>> recordsByPartition = new LinkedHashMap<>();
        Set<ConsumerRecord<K, V>> tracedRecords = Collections.newSetFromMap(new IdentityHashMap<>());
        for (TopicPartition topicPartition : consumerRecords.partitions()) {
            List<ConsumerRecord<K, V>> partitionRecords = consumerRecords.records(topicPartition);
            recordsByPartition.put(topicPartition, partitionRecords);
            for (ConsumerRecord<K, V> consumerRecord : partitionRecords) {
                if (!kafkaTelemetry.excludeTopic(consumerRecord.topic()) && kafkaTelemetry.filterConsumerRecord(consumerRecord, consumer)) {
                    tracedRecords.add(consumerRecord);
                }
            }
        }
        if (tracedRecords.isEmpty()) {
            return consumerRecords;
        }
        // read once on the polling thread: the records can be processed on other threads while the consumer is polled again
        return new TracingConsumerRecords(recordsByPartition, consumerRecords.nextOffsets(), tracedRecords,
            KafkaUtil.getConsumerGroup(consumer), KafkaUtil.getClientId(consumer));
    }

    @Override
    public void commitSync() {
        runWithInactiveContext(consumer::commitSync);
    }

    @Override
    public void commitSync(Duration duration) {
        runWithInactiveContext(() -> consumer.commitSync(duration));
    }

    @Override
    public void commitSync(Map<TopicPartition, OffsetAndMetadata> map) {
        runWithInactiveContext(() -> consumer.commitSync(map));
    }

    @Override
    public void commitSync(Map<TopicPartition, OffsetAndMetadata> map, Duration duration) {
        runWithInactiveContext(() -> consumer.commitSync(map, duration));
    }

    @Override
    public void commitAsync() {
        runWithInactiveContext(consumer::commitAsync);
    }

    @Override
    public void commitAsync(OffsetCommitCallback offsetCommitCallback) {
        runWithInactiveContext(() -> consumer.commitAsync(offsetCommitCallback));
    }

    @Override
    public void commitAsync(Map<TopicPartition, OffsetAndMetadata> map, OffsetCommitCallback offsetCommitCallback) {
        runWithInactiveContext(() -> consumer.commitAsync(map, offsetCommitCallback));
    }

    @Override
    public void registerMetricForSubscription(KafkaMetric kafkaMetric) {
        runWithInactiveContext(() -> consumer.registerMetricForSubscription(kafkaMetric));
    }

    @Override
    public void unregisterMetricFromSubscription(KafkaMetric kafkaMetric) {
        runWithInactiveContext(() -> consumer.unregisterMetricFromSubscription(kafkaMetric));
    }

    @Override
    public void seek(TopicPartition topicPartition, long l) {
        runWithInactiveContext(() -> consumer.seek(topicPartition, l));
    }

    @Override
    public void seek(TopicPartition topicPartition, OffsetAndMetadata offsetAndMetadata) {
        runWithInactiveContext(() -> consumer.seek(topicPartition, offsetAndMetadata));
    }

    @Override
    public void seekToBeginning(Collection<TopicPartition> collection) {
        runWithInactiveContext(() -> consumer.seekToBeginning(collection));
    }

    @Override
    public void seekToEnd(Collection<TopicPartition> collection) {
        runWithInactiveContext(() -> consumer.seekToEnd(collection));
    }

    @Override
    public long position(TopicPartition topicPartition) {
        return withInactiveContext(() -> consumer.position(topicPartition));
    }

    @Override
    public long position(TopicPartition topicPartition, Duration duration) {
        return withInactiveContext(() -> consumer.position(topicPartition, duration));
    }

    @Override
    public Map<TopicPartition, OffsetAndMetadata> committed(Set<TopicPartition> set) {
        return withInactiveContext(() -> consumer.committed(set));
    }

    @Override
    public Map<TopicPartition, OffsetAndMetadata> committed(Set<TopicPartition> set, Duration duration) {
        return withInactiveContext(() -> consumer.committed(set, duration));
    }

    @Override
    public Uuid clientInstanceId(Duration duration) {
        return withInactiveContext(() -> consumer.clientInstanceId(duration));
    }

    @Override
    public Map<MetricName, ? extends Metric> metrics() {
        return withInactiveContext(consumer::metrics);
    }

    @Override
    public List<PartitionInfo> partitionsFor(String s) {
        return withInactiveContext(() -> consumer.partitionsFor(s));
    }

    @Override
    public List<PartitionInfo> partitionsFor(String s, Duration duration) {
        return withInactiveContext(() -> consumer.partitionsFor(s, duration));
    }

    @Override
    public Map<String, List<PartitionInfo>> listTopics() {
        return withInactiveContext(consumer::listTopics);
    }

    @Override
    public Map<String, List<PartitionInfo>> listTopics(Duration duration) {
        return withInactiveContext(() -> consumer.listTopics(duration));
    }

    @Override
    public Set<TopicPartition> paused() {
        return withInactiveContext(consumer::paused);
    }

    @Override
    public void pause(Collection<TopicPartition> collection) {
        runWithInactiveContext(() -> consumer.pause(collection));
    }

    @Override
    public void resume(Collection<TopicPartition> collection) {
        runWithInactiveContext(() -> consumer.resume(collection));
    }

    @Override
    public Map<TopicPartition, OffsetAndTimestamp> offsetsForTimes(Map<TopicPartition, Long> map) {
        return withInactiveContext(() -> consumer.offsetsForTimes(map));
    }

    @Override
    public Map<TopicPartition, OffsetAndTimestamp> offsetsForTimes(Map<TopicPartition, Long> map, Duration duration) {
        return withInactiveContext(() -> consumer.offsetsForTimes(map, duration));
    }

    @Override
    public Map<TopicPartition, Long> beginningOffsets(Collection<TopicPartition> collection) {
        return withInactiveContext(() -> consumer.beginningOffsets(collection));
    }

    @Override
    public Map<TopicPartition, Long> beginningOffsets(Collection<TopicPartition> collection, Duration duration) {
        return withInactiveContext(() -> consumer.beginningOffsets(collection, duration));
    }

    @Override
    public Map<TopicPartition, Long> endOffsets(Collection<TopicPartition> collection) {
        return withInactiveContext(() -> consumer.endOffsets(collection));
    }

    @Override
    public Map<TopicPartition, Long> endOffsets(Collection<TopicPartition> collection, Duration duration) {
        return withInactiveContext(() -> consumer.endOffsets(collection, duration));
    }

    @Override
    public OptionalLong currentLag(TopicPartition topicPartition) {
        return withInactiveContext(() -> consumer.currentLag(topicPartition));
    }

    @Override
    public ConsumerGroupMetadata groupMetadata() {
        return withInactiveContext(consumer::groupMetadata);
    }

    @Override
    public void enforceRebalance() {
        runWithInactiveContext(consumer::enforceRebalance);
    }

    @Override
    public void enforceRebalance(String s) {
        runWithInactiveContext(() -> consumer.enforceRebalance(s));
    }

    @Override
    public void close() {
        closeActiveRecordContext();
        endDetachedRecordContexts(true);
        consumer.close();
    }

    @Override
    public void close(Duration duration) {
        closeActiveRecordContext();
        endDetachedRecordContexts(true);
        consumer.close(CloseOptions.timeout(duration));
    }

    @Override
    public void close(CloseOptions closeOptions) {
        closeActiveRecordContext();
        endDetachedRecordContexts(true);
        consumer.close(closeOptions);
    }

    @Override
    public void wakeup() {
        consumer.wakeup();
    }

    /**
     * Ends the record context the current thread activated, at a processing boundary (the next record, a poll or
     * closing the consumer) where the listener has returned.
     */
    private void closeActiveRecordContext() {
        ActiveRecordContext current = activeRecordContext.get();
        if (current != null) {
            close(current);
        }
    }

    /**
     * Ends the record context the current thread activated when a listener uses the consumer (for example
     * {@code commitSync}), unless the listener still has its own scope open on top of the record context: closing
     * the record scope under it would be out of order and leave the ended record current once the listener's scope
     * closes. The record context then ends at the next processing boundary.
     */
    private void closeUnwoundRecordContext() {
        ActiveRecordContext current = activeRecordContext.get();
        if (current != null && isInnermost(current)) {
            close(current);
        }
    }

    /**
     * Whether the record context is still the innermost one: neither the OpenTelemetry context nor the Micronaut
     * propagated context has been replaced since it was activated. A listener can open a nested Micronaut scope that
     * only adds an element unrelated to tracing, which keeps the OpenTelemetry context unchanged.
     *
     * @param current The record context of the current thread
     * @return Whether closing it now is in order
     */
    private static boolean isInnermost(ActiveRecordContext current) {
        if (Context.current() != current.consumerRecordContext.context()) {
            return false;
        }
        return current.propagatedContext == null
            || PropagatedContext.find().orElse(null) == current.propagatedContext;
    }

    /**
     * Ends the process spans of the records read by index on other threads.
     *
     * @param closing Whether the consumer closes: no record read by index afterwards starts a process span
     */
    private void endDetachedRecordContexts(boolean closing) {
        List<KafkaTelemetry.ConsumerRecordContext> ended;
        synchronized (detachedRecordContexts) {
            closed |= closing;
            if (detachedRecordContexts.isEmpty()) {
                return;
            }
            ended = new ArrayList<>(detachedRecordContexts.values());
            detachedRecordContexts.clear();
        }
        for (KafkaTelemetry.ConsumerRecordContext recordContext : ended) {
            kafkaTelemetry.endConsumerRecordSpan(recordContext);
        }
    }

    /**
     * Ends the record context the current thread activated if the given iterator activated it.
     *
     * @param owner The iterator or list that reached its end
     */
    private void closeRecordContextOwnedBy(Object owner) {
        ActiveRecordContext current = activeRecordContext.get();
        if (current != null && current.owner == owner) {
            close(current);
        }
    }

    private void close(ActiveRecordContext current) {
        activeRecordContext.remove();
        try {
            // close in reverse order of opening: Micronaut propagated context first, then the OTel scope
            if (current.propagatedContextScope != null) {
                current.propagatedContextScope.close();
            }
        } finally {
            try {
                current.scope.close();
            } finally {
                kafkaTelemetry.endConsumerRecordSpan(current.consumerRecordContext);
            }
        }
    }

    /**
     * Populates the Micronaut {@link PropagatedContext} with the record's OpenTelemetry context so that
     * {@code @Async} methods and Micronaut-instrumented executors invoked from the listener continue the
     * record's trace.
     *
     * <p>The record context has to remain active across separate iterator calls (the listener body runs
     * outside of this wrapper's call frames), so a callback-based propagation API cannot be used here and the
     * scope-returning API is required. That API is only supported in thread-local propagation mode; in
     * scoped-value mode only the OpenTelemetry context is made current.</p>
     *
     * @param context The record's OpenTelemetry context
     * @return The propagated context to make current, or {@code null} if propagation is not supported
     */
    private static @Nullable PropagatedContext propagatedContext(Context context) {
        if (PropagatedContextConfiguration.get() != PropagatedContextConfiguration.Mode.THREAD_LOCAL) {
            return null;
        }
        return PropagatedContext.getOrEmpty().plus(new OpenTelemetryPropagationContext(context));
    }

    @SuppressWarnings("deprecation")
    private static PropagatedContext.Scope propagate(PropagatedContext propagatedContext) {
        return propagatedContext.propagate();
    }

    private <T> T withInactiveContext(Supplier<T> supplier) {
        closeUnwoundRecordContext();
        return supplier.get();
    }

    private void runWithInactiveContext(Runnable runnable) {
        closeUnwoundRecordContext();
        runnable.run();
    }

    private final class TracingConsumerRecords extends ConsumerRecords<K, V> {

        private final Set<ConsumerRecord<K, V>> tracedRecords;
        private final @Nullable String consumerGroup;
        private final @Nullable String clientId;
        private final Thread pollingThread = Thread.currentThread();

        private TracingConsumerRecords(Map<TopicPartition, List<ConsumerRecord<K, V>>> recordsByPartition,
                                       Map<TopicPartition, OffsetAndMetadata> nextOffsets,
                                       Set<ConsumerRecord<K, V>> tracedRecords,
                                       @Nullable String consumerGroup,
                                       @Nullable String clientId) {
            // the records keep the next offsets of the polled records: the deprecated constructor taints them
            super(recordsByPartition, nextOffsets);
            this.tracedRecords = tracedRecords;
            this.consumerGroup = consumerGroup;
            this.clientId = clientId;
        }

        @Override
        public Iterator<ConsumerRecord<K, V>> iterator() {
            return instrumentedIterator(super.iterator());
        }

        @Override
        public List<ConsumerRecord<K, V>> records(TopicPartition partition) {
            return instrumentedRecords(super.records(partition));
        }

        @Override
        public Iterable<ConsumerRecord<K, V>> records(String topic) {
            return () -> instrumentedIterator(super.records(topic).iterator());
        }

        private List<ConsumerRecord<K, V>> instrumentedRecords(List<ConsumerRecord<K, V>> records) {
            return new AbstractList<>() {
                @Override
                public ConsumerRecord<K, V> get(int index) {
                    return activateIndexedRecord(records.get(index), this);
                }

                @Override
                public int size() {
                    return records.size();
                }

                @Override
                public Iterator<ConsumerRecord<K, V>> iterator() {
                    return instrumentedIterator(records.iterator());
                }

                @Override
                public ListIterator<ConsumerRecord<K, V>> listIterator(int index) {
                    return instrumentedListIterator(records.listIterator(index));
                }

                @Override
                public List<ConsumerRecord<K, V>> subList(int fromIndex, int toIndex) {
                    // the iterator of the JDK sublist checks its own end without calling hasNext() on the
                    // instrumented iterator, which would leave the last record current once it is exhausted
                    return instrumentedRecords(records.subList(fromIndex, toIndex));
                }
            };
        }

        private Iterator<ConsumerRecord<K, V>> instrumentedIterator(Iterator<ConsumerRecord<K, V>> iterator) {
            closeActiveRecordContext();
            return new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return hasNextWithContext(iterator.hasNext(), this);
                }

                @Override
                public ConsumerRecord<K, V> next() {
                    return activateNextRecord(iterator.next(), this);
                }
            };
        }

        private ListIterator<ConsumerRecord<K, V>> instrumentedListIterator(ListIterator<ConsumerRecord<K, V>> iterator) {
            closeActiveRecordContext();
            return new ListIterator<>() {
                @Override
                public boolean hasNext() {
                    return hasNextWithContext(iterator.hasNext(), this);
                }

                @Override
                public ConsumerRecord<K, V> next() {
                    return activateNextRecord(iterator.next(), this);
                }

                @Override
                public boolean hasPrevious() {
                    return hasNextWithContext(iterator.hasPrevious(), this);
                }

                @Override
                public ConsumerRecord<K, V> previous() {
                    return activateNextRecord(iterator.previous(), this);
                }

                @Override
                public int nextIndex() {
                    return iterator.nextIndex();
                }

                @Override
                public int previousIndex() {
                    return iterator.previousIndex();
                }

                @Override
                public void remove() {
                    iterator.remove();
                }

                @Override
                public void set(ConsumerRecord<K, V> consumerRecord) {
                    iterator.set(consumerRecord);
                }

                @Override
                public void add(ConsumerRecord<K, V> consumerRecord) {
                    iterator.add(consumerRecord);
                }
            };
        }

        private ConsumerRecord<K, V> activateIndexedRecord(ConsumerRecord<K, V> consumerRecord, Object owner) {
            ActiveRecordContext current = activeRecordContext.get();
            if (current != null && current.consumerRecord == consumerRecord) {
                // repeated indexed access to the record being processed: keep its current process span
                return consumerRecord;
            }
            if (Thread.currentThread() != pollingThread) {
                // switching to indexed access is a processing boundary for a record this thread iterated, unless
                // the worker still has its own scope open on top of that record's context: the record then ends
                // at the next processing boundary, once that scope has closed
                closeUnwoundRecordContext();
                // no processing boundary tells when another thread is done with an indexed record
                return startDetachedRecord(consumerRecord);
            }
            return activateNextRecord(consumerRecord, owner);
        }

        /**
         * Starts the process span of a record read by index on a thread other than the polling thread without making
         * its context current there. The span ends at the next poll or when the consumer closes; once the consumer
         * is closed, no span starts.
         *
         * @param consumerRecord The record
         * @return The record
         */
        private ConsumerRecord<K, V> startDetachedRecord(ConsumerRecord<K, V> consumerRecord) {
            if (tracedRecords.contains(consumerRecord)) {
                synchronized (detachedRecordContexts) {
                    if (!closed && !detachedRecordContexts.containsKey(consumerRecord)) {
                        // not from the context current on the worker, which can be the one of another record: its
                        // consumer process span would suppress this one, which is traced from its own headers
                        KafkaTelemetry.ConsumerRecordContext consumerRecordContext = kafkaTelemetry.startConsumerRecordSpan(
                            Context.root(), consumerRecord, consumerGroup, clientId);
                        if (consumerRecordContext != null) {
                            detachedRecordContexts.put(consumerRecord, consumerRecordContext);
                        }
                    }
                }
            }
            return consumerRecord;
        }

        /**
         * Activates the context of a record on the current thread.
         *
         * @param consumerRecord The record
         * @param owner The iterator or list that returned the record: only reaching its end closes the context
         * @return The record
         */
        private ConsumerRecord<K, V> activateNextRecord(ConsumerRecord<K, V> consumerRecord, Object owner) {
            closeActiveRecordContext();
            if (tracedRecords.contains(consumerRecord)) {
                KafkaTelemetry.ConsumerRecordContext consumerRecordContext = kafkaTelemetry.startConsumerRecordSpan(consumerRecord, consumerGroup, clientId);
                if (consumerRecordContext != null) {
                    activeRecordContext.set(activate(consumerRecord, consumerRecordContext, owner));
                }
            }
            return consumerRecord;
        }

        private ActiveRecordContext activate(ConsumerRecord<K, V> consumerRecord, KafkaTelemetry.ConsumerRecordContext consumerRecordContext, Object owner) {
            Context context = consumerRecordContext.context();
            Scope scope = context.makeCurrent();
            try {
                PropagatedContext propagatedContext = propagatedContext(context);
                PropagatedContext.Scope propagatedContextScope = propagatedContext == null ? null : propagate(propagatedContext);
                return new ActiveRecordContext(consumerRecord, consumerRecordContext, owner, scope, propagatedContext, propagatedContextScope);
            } catch (RuntimeException | Error e) {
                scope.close();
                kafkaTelemetry.endConsumerRecordSpan(consumerRecordContext);
                throw e;
            }
        }

        private boolean hasNextWithContext(boolean hasNext, Object owner) {
            if (!hasNext) {
                closeRecordContextOwnedBy(owner);
            }
            return hasNext;
        }
    }

    private record ActiveRecordContext(ConsumerRecord<?, ?> consumerRecord,
                                       KafkaTelemetry.ConsumerRecordContext consumerRecordContext,
                                       Object owner,
                                       Scope scope,
                                       @Nullable PropagatedContext propagatedContext,
                                       PropagatedContext.@Nullable Scope propagatedContextScope) {
    }
}
