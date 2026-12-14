/*
 * Copyright 2017-2023 original authors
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

import java.util.Map;
import java.util.Objects;


import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerInterceptor;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.jspecify.annotations.Nullable;

/**
 * Default tracing producer kafka interceptor. Altrernative way to connect tracing
 * to your kafka records. If you want to trace records, just connect this default implementation
 * producer interceptor to kafka. If you want to customize filter messages to trace, then
 * you need to override method filterRecord in child class and connect it to kafka. *
 * @param <K> key class
 * @param <V> value class
 *
 * @since 5.0.0
 */
public class TracingProducerInterceptor<K extends @Nullable Object, V extends @Nullable Object> implements ProducerInterceptor<K, V> {

    @Nullable
    private String clientId;

    @Override
    public ProducerRecord<K, V> onSend(ProducerRecord<K, V> producerRecord) {

        KafkaTelemetry kafkaTelemetry = KafkaTelemetryHelper.getKafkaTelemetry();
        if (kafkaTelemetry.excludeTopic(producerRecord.topic())) {
            return producerRecord;
        }
        if (!filterRecord(producerRecord, clientId)) {
            return producerRecord;
        }

        kafkaTelemetry.buildAndInjectSpan(producerRecord, clientId);
        return producerRecord;
    }

    /**
     * Override this method if you need to set custom condition or logic to filter message to trace.
     *
     * @param record producer record
     * @param clientId clinet ID
     *
     * @return true if this record need to trace, false - otherwise
     */
    public boolean filterRecord(ProducerRecord<K, V> record, @Nullable String clientId) {
        return true;
    }

    @Override
    public void onAcknowledgement(@Nullable RecordMetadata recordMetadata, @Nullable Exception e) {
    }

    @Override
    public void close() {
    }

    @Override
    public void configure(Map<String, ?> map) {
        clientId = Objects.toString(map.get(ProducerConfig.CLIENT_ID_CONFIG), null);
    }
}
