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
package io.micronaut.tracing.opentelemetry.instrument.jms;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.jms.model.JMSDestinationType;
import io.micronaut.jms.observation.JMSMessageObserver;
import io.micronaut.jms.observation.JMSObservation;
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapPropagator;
import io.opentelemetry.instrumentation.api.incubator.semconv.messaging.MessagingAttributesExtractor;
import io.opentelemetry.instrumentation.api.incubator.semconv.messaging.MessagingOperationType;
import io.opentelemetry.instrumentation.api.incubator.semconv.messaging.MessagingSpanNameExtractor;
import io.opentelemetry.instrumentation.api.instrumenter.Instrumenter;
import io.opentelemetry.instrumentation.api.instrumenter.SpanKindExtractor;
import jakarta.inject.Singleton;
import jakarta.jms.JMSException;
import jakarta.jms.Message;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Creates the OpenTelemetry spans of the messages sent and received through Micronaut JMS, as a
 * {@link JMSMessageObserver}.
 *
 * <p>Sending a message with a {@code @JMSProducer} client or a {@code JmsProducer} template creates a
 * {@code PRODUCER} span ({@code publish}), started before the connection is taken, and writes the trace context into
 * the message properties once the message is created. Processing a message in a listener creates a {@code CONSUMER}
 * span ({@code process}) that continues the trace read from the message properties, and that is current, through
 * Micronaut's {@link PropagatedContext}, while the listener method and the success and error handlers run. Micronaut
 * JMS completes the observations with the exception or {@link Error} that the send or the processing failed with.</p>
 *
 * @since 8.4.0
 */
@Internal
@Singleton
final class JmsTelemetry implements JMSMessageObserver {

    static final String INSTRUMENTATION_NAME = "io.micronaut.tracing.jms";
    static final String PUBLISH = "publish";
    static final String PROCESS = "process";

    /**
     * The maximum number of message attributes of an Amazon SQS message, to which the SQS JMS provider maps the
     * message properties.
     */
    static final int SQS_MAX_PROPERTIES = 10;

    private static final String SQS_MESSAGE_PACKAGE = "com.amazon.sqs.javamessaging.";
    private static final String JMS_DEFINED_PREFIX = "JMSX";
    private static final String PROVIDER_DEFINED_PREFIX = "JMS_";
    private static final Logger LOG = LoggerFactory.getLogger(JmsTelemetry.class);

    private final Instrumenter<JmsRequest, Void> producerInstrumenter;
    private final Instrumenter<JmsRequest, Void> consumerInstrumenter;
    private final TextMapPropagator propagator;

    JmsTelemetry(OpenTelemetry openTelemetry) {
        JmsMessagingAttributesGetter getter = JmsMessagingAttributesGetter.INSTANCE;
        // the trace context is written into the message in beforeSend, once the message exists
        producerInstrumenter = Instrumenter.<JmsRequest, Void>builder(
                openTelemetry,
                INSTRUMENTATION_NAME,
                MessagingSpanNameExtractor.create(getter, MessagingOperationType.SEND, PUBLISH))
            .addAttributesExtractor(MessagingAttributesExtractor.create(getter, MessagingOperationType.SEND, PUBLISH))
            .buildInstrumenter(SpanKindExtractor.alwaysProducer());
        consumerInstrumenter = Instrumenter.<JmsRequest, Void>builder(
                openTelemetry,
                INSTRUMENTATION_NAME,
                MessagingSpanNameExtractor.create(getter, MessagingOperationType.PROCESS, PROCESS))
            .addAttributesExtractor(MessagingAttributesExtractor.create(getter, MessagingOperationType.PROCESS, PROCESS))
            .buildConsumerInstrumenter(JmsMessagePropertyAccessor.INSTANCE);
        propagator = openTelemetry.getPropagators().getTextMapPropagator();
    }

    @Override
    @Nullable
    public JMSObservation send(JMSDestinationType destinationType, String destination) {
        JmsRequest request = JmsRequest.send(destination);
        Context parentContext = Context.current();
        if (!producerInstrumenter.shouldStart(parentContext, request)) {
            return null;
        }
        Context context = producerInstrumenter.start(parentContext, request);
        return new SendObservation(context, request);
    }

    @Override
    @Nullable
    public JMSObservation process(JMSDestinationType destinationType, String destination, Message message) {
        JmsRequest request = JmsRequest.of(message, destination);
        // the parent is read from the message: the listener thread carries no trace of its own
        Context parentContext = Context.root();
        if (!consumerInstrumenter.shouldStart(parentContext, request)) {
            return null;
        }
        Context context = consumerInstrumenter.start(parentContext, request);
        return new ProcessObservation(context, request);
    }

    /**
     * Writes the trace context into the properties of a message, unless the provider cannot send the message with
     * the additional properties.
     *
     * @param context The context of the producer span
     * @param message The message to send
     */
    void inject(Context context, Message message) {
        Map<String, String> fields = new LinkedHashMap<>();
        propagator.inject(context, fields, (carrier, key, value) -> {
            if (carrier != null) {
                carrier.put(key, value);
            }
        });
        if (fields.isEmpty()) {
            return;
        }
        if (isSqs(message)) {
            int count = propertyCount(message, fields);
            if (count < 0 || count + fields.size() > SQS_MAX_PROPERTIES) {
                LOG.debug("The trace context is not added to the JMS message: Amazon SQS accepts at most {} message attributes",
                    SQS_MAX_PROPERTIES);
                return;
            }
        }
        fields.forEach((key, value) -> JmsMessagePropertyAccessor.set(message, key, value));
    }

    private static boolean isSqs(Message message) {
        return message.getClass().getName().startsWith(SQS_MESSAGE_PACKAGE);
    }

    /**
     * @return the number of application properties of the message other than the propagation fields, which are
     * replaced, or {@code -1} if they cannot be read. The properties defined by JMS ({@code JMSX}) and by the
     * provider ({@code JMS_}) are not sent as message attributes.
     */
    private static int propertyCount(Message message, Map<String, String> fields) {
        try {
            Enumeration<?> names = message.getPropertyNames();
            int count = 0;
            while (names != null && names.hasMoreElements()) {
                Object name = names.nextElement();
                if (name instanceof String s
                    && !s.startsWith(JMS_DEFINED_PREFIX)
                    && !s.startsWith(PROVIDER_DEFINED_PREFIX)
                    && !fields.containsKey(s.replace(JmsMessagePropertyAccessor.DASH, "-"))) {
                    count++;
                }
            }
            return count;
        } catch (JMSException | RuntimeException _) {
            return -1;
        }
    }

    /**
     * The observation of a message sent by a producer.
     */
    private final class SendObservation implements JMSObservation {

        private final Context context;
        private final JmsRequest request;

        SendObservation(Context context, JmsRequest request) {
            this.context = context;
            this.request = request;
        }

        @Override
        public void beforeSend(Message message) {
            request.message(message);
            inject(context, message);
        }

        @Override
        public void complete(@Nullable Throwable error) {
            producerInstrumenter.end(context, request, null, error);
        }
    }

    /**
     * The observation of a message processed by a listener.
     */
    private final class ProcessObservation implements JMSObservation {

        private final Context context;
        private final JmsRequest request;

        ProcessObservation(Context context, JmsRequest request) {
            this.context = context;
            this.request = request;
        }

        @Override
        public PropagatedContext propagatedContext(PropagatedContext propagatedContext) {
            // the span is current while the listener runs, and follows it to the threads the context propagates to
            return propagatedContext.plus(new OpenTelemetryPropagationContext(context));
        }

        @Override
        public void complete(@Nullable Throwable error) {
            consumerInstrumenter.end(context, request, null, error);
        }
    }
}
