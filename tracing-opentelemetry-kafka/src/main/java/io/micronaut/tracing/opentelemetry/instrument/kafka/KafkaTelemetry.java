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

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.util.CollectionUtils;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapPropagator;
import io.opentelemetry.context.propagation.TextMapSetter;
import io.opentelemetry.instrumentation.api.instrumenter.Instrumenter;
import io.opentelemetry.instrumentation.kafkaclients.common.v0_11.internal.KafkaHeadersSetter;
import io.opentelemetry.instrumentation.kafkaclients.common.v0_11.internal.KafkaProcessRequest;
import io.opentelemetry.instrumentation.kafkaclients.common.v0_11.internal.KafkaProducerRequest;
import io.opentelemetry.instrumentation.kafkaclients.common.v0_11.internal.KafkaUtil;
import io.opentelemetry.instrumentation.kafkaclients.common.v0_11.internal.OpenTelemetryMetricsReporter;
import io.opentelemetry.instrumentation.kafkaclients.common.v0_11.internal.OpenTelemetrySupplier;

import org.apache.kafka.clients.CommonClientConfigs;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.Callback;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.metrics.MetricsReporter;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The main class with opentelemetry-kafka logic.
 *
 * @since 5.0.0
 */
@Internal
public final class KafkaTelemetry {

    private static final Logger LOG = LoggerFactory.getLogger(KafkaTelemetry.class);
    private static final TextMapSetter<Headers> SETTER = KafkaHeadersSetter.INSTANCE;
    private static final Future<@Nullable RecordMetadata> EMPTY_FUTURE = CompletableFuture.completedFuture(null);

    private final OpenTelemetry openTelemetry;
    private final Instrumenter<KafkaProducerRequest, RecordMetadata> producerInstrumenter;
    private final Instrumenter<KafkaProducerRequest, RecordMetadata> producerInterceptorInstrumenter;
    private final Instrumenter<KafkaProcessRequest, Void> consumerProcessInstrumenter;
    @SuppressWarnings("rawtypes")
    private final Collection<KafkaTelemetryProducerTracingFilter> producerTracingFilters;
    @SuppressWarnings("rawtypes")
    private final Collection<KafkaTelemetryConsumerTracingFilter> consumerTracingFilters;
    private final KafkaTelemetryConfiguration kafkaTelemetryConfiguration;
    private final boolean producerPropagationEnabled;

    @SuppressWarnings("rawtypes")
    public KafkaTelemetry(OpenTelemetry openTelemetry,
                          Instrumenter<KafkaProducerRequest, RecordMetadata> producerInstrumenter,
                          Instrumenter<KafkaProcessRequest, Void> consumerProcessInstrumenter,
                          Collection<KafkaTelemetryProducerTracingFilter> producerTracingFilters,
                          Collection<KafkaTelemetryConsumerTracingFilter> consumerTracingFilters,
                          KafkaTelemetryConfiguration kafkaTelemetryConfiguration,
                          boolean producerPropagationEnabled) {
        this(openTelemetry, producerInstrumenter, producerInstrumenter, consumerProcessInstrumenter, producerTracingFilters,
            consumerTracingFilters, kafkaTelemetryConfiguration, producerPropagationEnabled);
    }

    /**
     * @param openTelemetry the OpenTelemetry instance
     * @param producerInstrumenter the instrumenter of the wrapped producer sends, ended on the send completion
     * @param producerInterceptorInstrumenter the instrumenter of the producer interceptor sends, ended when the
     *     record is sent, without waiting for the acknowledgement
     * @param consumerProcessInstrumenter the consumer process instrumenter
     * @param producerTracingFilters the producer tracing filters
     * @param consumerTracingFilters the consumer tracing filters
     * @param kafkaTelemetryConfiguration the configuration
     * @param producerPropagationEnabled whether the trace context is injected in the produced records
     */
    // the dependencies of the telemetry, assembled by KafkaTelemetryBuilder
    @SuppressWarnings({"rawtypes", "java:S107"})
    KafkaTelemetry(OpenTelemetry openTelemetry,
                   Instrumenter<KafkaProducerRequest, RecordMetadata> producerInstrumenter,
                   Instrumenter<KafkaProducerRequest, RecordMetadata> producerInterceptorInstrumenter,
                   Instrumenter<KafkaProcessRequest, Void> consumerProcessInstrumenter,
                   Collection<KafkaTelemetryProducerTracingFilter> producerTracingFilters,
                   Collection<KafkaTelemetryConsumerTracingFilter> consumerTracingFilters,
                   KafkaTelemetryConfiguration kafkaTelemetryConfiguration,
                   boolean producerPropagationEnabled) {
        this.openTelemetry = openTelemetry;
        this.producerInstrumenter = producerInstrumenter;
        this.producerInterceptorInstrumenter = producerInterceptorInstrumenter;
        this.consumerProcessInstrumenter = consumerProcessInstrumenter;
        this.producerTracingFilters = producerTracingFilters;
        this.consumerTracingFilters = consumerTracingFilters;
        this.kafkaTelemetryConfiguration = kafkaTelemetryConfiguration;
        this.producerPropagationEnabled = producerPropagationEnabled;
    }

    /**
     * Returns a new KafkaTelemetry configured with the given {@link OpenTelemetry}.
     *
     * @param openTelemetry openTelemetry instance
     * @param kafkaTelemetryConfiguration kafkaTelemetryProperties instance
     * @param consumerTracingFilters list of consumerTracingFilters
     * @param producerTracingFilters list of producerTracingFilters
     *
     * @return kafkaTelemetry instance
     */
    @SuppressWarnings("rawtypes")
    public static KafkaTelemetry create(OpenTelemetry openTelemetry, KafkaTelemetryConfiguration kafkaTelemetryConfiguration,
                                        Collection<KafkaTelemetryConsumerTracingFilter> consumerTracingFilters,
                                        Collection<KafkaTelemetryProducerTracingFilter> producerTracingFilters) {
        return builder(openTelemetry, kafkaTelemetryConfiguration, consumerTracingFilters, producerTracingFilters).build();
    }

    /**
     * Returns a new {@link KafkaTelemetryBuilder} configured with the given {@link OpenTelemetry}.
     *
     * @param openTelemetry openTelemetry instance
     * @param kafkaTelemetryConfiguration kafkaTelemetryProperties instance
     * @param consumerTracingFilters list of consumerTracingFilters
     * @param producerTracingFilters list of producerTracingFilters
     *
     * @return KafkaTelemetryBuilder object
     */
    @SuppressWarnings("rawtypes")
    public static KafkaTelemetryBuilder builder(OpenTelemetry openTelemetry, KafkaTelemetryConfiguration kafkaTelemetryConfiguration,
                                                Collection<KafkaTelemetryConsumerTracingFilter> consumerTracingFilters,
                                                Collection<KafkaTelemetryProducerTracingFilter> producerTracingFilters) {
        return new KafkaTelemetryBuilder(openTelemetry, kafkaTelemetryConfiguration, consumerTracingFilters, producerTracingFilters);
    }

    private TextMapPropagator propagator() {
        return openTelemetry.getPropagators().getTextMapPropagator();
    }

    /**
     * Produces a set of kafka client config properties (consumer or producer) to register a {@link
     * MetricsReporter} that records metrics to an {@code openTelemetry} instance. Add these resulting
     * properties to the configuration map used to initialize a {@link KafkaConsumer} or {@link
     * KafkaProducer}.
     *
     * <p>For producers:
     *
     * <pre>{@code
     * //    Map<String, Object> config = new HashMap<>();
     * //    config.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, ...);
     * //    config.putAll(kafkaTelemetry.metricConfigProperties());
     * //    try (KafkaProducer<?, ?> producer = new KafkaProducer<>(config)) { ... }
     * }</pre>
     *
     * <p>For consumers:
     *
     * <pre>{@code
     * //    Map<String, Object> config = new HashMap<>();
     * //    config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, ...);
     * //    config.putAll(kafkaTelemetry.metricConfigProperties());
     * //    try (KafkaConsumer<?, ?> consumer = new KafkaConsumer<>(config)) { ... }
     * }</pre>
     *
     * @return the kafka client properties
     */
    public Map<String, ?> metricConfigProperties() {
        Map<String, Object> config = new HashMap<>();
        config.put(CommonClientConfigs.METRIC_REPORTER_CLASSES_CONFIG, OpenTelemetryMetricsReporter.class.getName());
        config.put(OpenTelemetryMetricsReporter.CONFIG_KEY_OPENTELEMETRY_SUPPLIER, new OpenTelemetrySupplier(openTelemetry));
        config.put(OpenTelemetryMetricsReporter.CONFIG_KEY_OPENTELEMETRY_INSTRUMENTATION_NAME, KafkaTelemetryBuilder.INSTRUMENTATION_NAME);
        return config;
    }

    /**
     * Build and inject span into record.
     *
     * @param record the producer record to inject span info.
     * @param clientId producer client ID
     * @param <K> key class
     * @param <V> value class
     */
    public <K extends @Nullable Object, V extends @Nullable Object> void buildAndInjectSpan(ProducerRecord<K, V> record, @Nullable String clientId) {
        Context parentContext = Context.current();
        KafkaProducerRequest request = KafkaProducerRequest.create(record, clientId, null);

        if (!producerInterceptorInstrumenter.shouldStart(parentContext, request)) {
            return;
        }

        Context context = producerInterceptorInstrumenter.start(parentContext, request);
        if (producerPropagationEnabled) {
            try {
                propagator().inject(context, record.headers(), SETTER);
            } catch (Throwable t) {
                // it can happen if headers are read only (when record is sent second time)
                LOG.warn("Failed to inject span context. sending record second time?", t);
            }
        }
        producerInterceptorInstrumenter.end(context, request, null, null);
    }

    /**
     * Build and inject span into record.
     *
     * @param record the producer record to inject span info.
     * @param producer the producer
     * @param callback the producer send callback
     * @param sendFn send function, or {@code null} to only start and end the span
     * @param <K> key class
     * @param <V> value class
     *
     * @return send function's result, or a future completed with {@code null} when {@code sendFn} is {@code null}
     */
    // errors such as AssertionError must end the span too; the throwable is rethrown unchanged
    @SuppressWarnings("java:S1181")
    public <K extends @Nullable Object, V extends @Nullable Object> Future<@Nullable RecordMetadata> buildAndInjectSpan(ProducerRecord<K, V> record, Producer<K, V> producer, @Nullable Callback callback,
                                                            @Nullable BiFunction<ProducerRecord<K, V>, @Nullable Callback, Future<RecordMetadata>> sendFn) {
        Context parentContext = Context.current();
        KafkaProducerRequest request = KafkaProducerRequest.create(record, producer, KafkaUtil.extractBootstrapServers(producer));
        if (!producerInstrumenter.shouldStart(parentContext, request)) {
            return sendFn == null ? EMPTY_FUTURE : sendFn.apply(record, callback);
        }

        Context context = producerInstrumenter.start(parentContext, request);
        try (Scope ignored = context.makeCurrent()) {
            if (producerPropagationEnabled) {
                try {
                    propagator().inject(context, record.headers(), SETTER);
                } catch (Throwable t) {
                    // it can happen if headers are read only (when record is sent second time)
                    LOG.warn("Failed to inject span context. sending record second time?", t);
                }
            }
        }
        if (sendFn == null) {
            producerInstrumenter.end(context, request, null, null);
            return EMPTY_FUTURE;
        }

        // the span (and the send duration) ends once: on the send completion, or when the send fails synchronously
        ProducerCallback producerCallback = new ProducerCallback(callback, parentContext, context, request);
        try {
            return sendFn.apply(record, producerCallback);
        } catch (RuntimeException | Error e) {
            producerCallback.end(null, e);
            throw e;
        }
    }

    public <K extends @Nullable Object, V extends @Nullable Object> void buildAndFinishSpan(ConsumerRecords<K, V> records, @Nullable String consumerGroup, @Nullable String clientId) {
        Context currentContext = Context.current();
        for (ConsumerRecord<K, V> record : records) {
            processConsumerRecord(currentContext, record, consumerGroup, clientId);
        }
    }

    public <K extends @Nullable Object, V extends @Nullable Object> void buildAndFinishSpan(List<ConsumerRecord<K, V>> records, Consumer<K, V> consumer) {
        buildAndFinishSpan(records, KafkaUtil.getConsumerGroup(consumer), KafkaUtil.getClientId(consumer));
    }

    public <K extends @Nullable Object, V extends @Nullable Object> void buildAndFinishSpan(List<ConsumerRecord<K, V>> records, @Nullable String consumerGroup, @Nullable String clientId) {
        Context currentContext = Context.current();
        for (ConsumerRecord<K, V> record : records) {
            processConsumerRecord(currentContext, record, consumerGroup, clientId);
        }
    }

    /**
     * Starts the process span of a record. The consumer group and client id are passed in rather than read from
     * the consumer because records can be processed on a worker thread while the consumer, which is not thread
     * safe, is polled again.
     */
    <K extends @Nullable Object, V extends @Nullable Object> @Nullable ConsumerRecordContext startConsumerRecordSpan(ConsumerRecord<K, V> consumerRecord, @Nullable String consumerGroup, @Nullable String clientId) {
        return startConsumerRecordSpan(Context.current(), consumerRecord, consumerGroup, clientId);
    }

    /**
     * Starts the process span of a record with the given parent context, to which the trace context of the
     * record headers applies.
     */
    <K extends @Nullable Object, V extends @Nullable Object> @Nullable ConsumerRecordContext startConsumerRecordSpan(Context parentContext, ConsumerRecord<K, V> consumerRecord,
                                                                   @Nullable String consumerGroup, @Nullable String clientId) {
        KafkaProcessRequest request = KafkaProcessRequest.create(consumerRecord, consumerGroup, clientId, null);
        if (!consumerProcessInstrumenter.shouldStart(parentContext, request)) {
            return null;
        }
        return new ConsumerRecordContext(request, consumerProcessInstrumenter.start(parentContext, request));
    }

    void endConsumerRecordSpan(ConsumerRecordContext consumerRecordContext) {
        consumerProcessInstrumenter.end(consumerRecordContext.context(), consumerRecordContext.request(), null, null);
    }

    private <K extends @Nullable Object, V extends @Nullable Object> void processConsumerRecord(Context parentContext, ConsumerRecord<K, V> record, @Nullable String consumerGroup, @Nullable String clientId) {
        KafkaProcessRequest request = KafkaProcessRequest.create(record, consumerGroup, clientId, null);
        if (!consumerProcessInstrumenter.shouldStart(parentContext, request)) {
            return;
        }
        Context current = consumerProcessInstrumenter.start(parentContext, request);
        consumerProcessInstrumenter.end(current, request, null, null);
    }

    /**
     * Returns `true` if current topic need to exclude for tracing.
     *
     * @param topic the topic
     *
     * @return nedd or not exclude topic for tracing.
     */
    public boolean excludeTopic(String topic) {
        if (CollectionUtils.isNotEmpty(kafkaTelemetryConfiguration.getIncludedTopics())) {
            for (String includedTopic : kafkaTelemetryConfiguration.getIncludedTopics()) {
                if (includedTopic.equalsIgnoreCase(topic)) {
                    return false;
                }
            }
            return true;
        }
        if (CollectionUtils.isNotEmpty(kafkaTelemetryConfiguration.getExcludedTopics())) {
            for (String excludedTopic : kafkaTelemetryConfiguration.getExcludedTopics()) {
                if (excludedTopic.equalsIgnoreCase(topic)) {
                    return true;
                }
            }
        }
        return false;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public <K extends @Nullable Object, V extends @Nullable Object> boolean filterConsumerRecord(ConsumerRecord<K, V> record, Consumer<K, V> consumer) {
        if (CollectionUtils.isEmpty(consumerTracingFilters)) {
            return true;
        }
        for (KafkaTelemetryConsumerTracingFilter filter : consumerTracingFilters) {
            if (!filter.filter(record, consumer)) {
                return false;
            }
        }
        return true;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public <K extends @Nullable Object, V extends @Nullable Object> boolean filterProducerRecord(ProducerRecord<K, V> record, Producer<K, V> producer) {
        if (CollectionUtils.isEmpty(producerTracingFilters)) {
            return true;
        }
        for (KafkaTelemetryProducerTracingFilter filter : producerTracingFilters) {
            if (!filter.filter(record, producer)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns a decorated {@link Producer} that consumes spans for each produced message.
     *
     * @param <K> key class
     * @param <V> value class
     * @param producer kafka consumer
     *
     * @return proxy object with tracing logic for producer
     */
    @SuppressWarnings("unchecked")
    public <K extends @Nullable Object, V extends @Nullable Object> Producer<K, V> wrap(Producer<K, V> producer) {
        return new MicronautOtelKafkaProducer<>(producer, this);
    }

    /**
     * Returns a decorated {@link Consumer} that consumes spans for each received message.
     *
     * @param <K> key class
     * @param <V> value class
     * @param consumer kafka consumer
     *
     * @return proxy object with tracing logic for consumer
     */
    @SuppressWarnings("unchecked")
    public <K extends @Nullable Object, V extends @Nullable Object> Consumer<K, V> wrap(Consumer<K, V> consumer) {
        return new MicronautOtelKafkaConsumer<>(consumer, this);
    }

    public KafkaTelemetryConfiguration getKafkaTelemetryProperties() {
        return kafkaTelemetryConfiguration;
    }

    record ConsumerRecordContext(KafkaProcessRequest request, Context context) {
    }

    private final class ProducerCallback implements Callback {

        private final @Nullable Callback callback;
        private final Context parentContext;
        private final Context context;
        private final KafkaProducerRequest request;
        private final AtomicBoolean ended = new AtomicBoolean();

        private ProducerCallback(@Nullable Callback callback, Context parentContext, Context context, KafkaProducerRequest request) {
            this.callback = callback;
            this.parentContext = parentContext;
            this.context = context;
            this.request = request;
        }

        @Override
        public void onCompletion(@Nullable RecordMetadata metadata, @Nullable Exception exception) {
            end(metadata, exception);

            if (callback != null) {
                try (Scope ignored = parentContext.makeCurrent()) {
                    callback.onCompletion(metadata, exception);
                }
            }
        }

        void end(@Nullable RecordMetadata metadata, @Nullable Throwable error) {
            if (ended.compareAndSet(false, true)) {
                producerInstrumenter.end(context, request, metadata, error);
            }
        }
    }
}
