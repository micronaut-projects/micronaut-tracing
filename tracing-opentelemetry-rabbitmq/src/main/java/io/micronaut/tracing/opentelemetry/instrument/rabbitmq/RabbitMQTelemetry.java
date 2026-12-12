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
package io.micronaut.tracing.opentelemetry.instrument.rabbitmq;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Consumer;
import com.rabbitmq.client.Envelope;
import com.rabbitmq.client.RecoverableChannel;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext;
import io.micronaut.rabbitmq.bind.RabbitConsumerState;
import io.micronaut.rabbitmq.connect.ChannelPool;
import io.micronaut.rabbitmq.reactive.RabbitPublishState;
import io.micronaut.rabbitmq.reactive.ReactivePublisher;
import io.micronaut.tracing.opentelemetry.utils.OpenTelemetryReactorPropagation;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapPropagator;
import org.jspecify.annotations.Nullable;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * RabbitMQ telemetry support based on bean wrappers.
 *
 * @since 8.4.0
 */
@Internal
public final class RabbitMQTelemetry {

    static final AttributeKey<String> MESSAGING_SYSTEM = AttributeKey.stringKey("messaging.system");
    static final AttributeKey<String> MESSAGING_OPERATION = AttributeKey.stringKey("messaging.operation");
    static final AttributeKey<String> MESSAGING_OPERATION_NAME = AttributeKey.stringKey("messaging.operation.name");
    static final AttributeKey<String> MESSAGING_OPERATION_TYPE = AttributeKey.stringKey("messaging.operation.type");
    static final AttributeKey<String> ERROR_TYPE = AttributeKey.stringKey("error.type");
    static final AttributeKey<String> EXCHANGE = AttributeKey.stringKey("messaging.rabbitmq.destination.exchange");
    static final AttributeKey<String> ROUTING_KEY = AttributeKey.stringKey("messaging.rabbitmq.destination.routing_key");
    static final AttributeKey<Long> DELIVERY_TAG = AttributeKey.longKey("messaging.rabbitmq.message.delivery_tag");
    static final AttributeKey<String> DESTINATION = AttributeKey.stringKey("messaging.destination.name");

    /**
     * The RabbitMQ direct reply-to pseudo-queue used for RPC replies.
     */
    static final String DIRECT_REPLY_TO = "amq.rabbitmq.reply-to";

    private static final String INSTRUMENTATION_NAME = "io.micronaut.tracing.rabbitmq";
    private static final String PUBLISH = "publish";

    private final Tracer tracer;
    private final TextMapPropagator propagator;

    RabbitMQTelemetry(OpenTelemetry openTelemetry) {
        this.tracer = openTelemetry.getTracer(INSTRUMENTATION_NAME);
        this.propagator = openTelemetry.getPropagators().getTextMapPropagator();
    }

    ReactivePublisher wrap(ReactivePublisher reactivePublisher) {
        return new TracingReactivePublisher(reactivePublisher, this);
    }

    ChannelPool wrap(ChannelPool channelPool) {
        return new TracingChannelPool(channelPool, this);
    }

    Channel wrap(Channel channel) {
        if (channel instanceof TracingChannel) {
            return channel;
        }
        if (channel instanceof RecoverableChannel recoverableChannel) {
            return new TracingRecoverableChannelWrapper(recoverableChannel, this);
        }
        return new TracingChannelWrapper(channel, this);
    }

    Channel unwrap(Channel channel) {
        if (channel instanceof TracingChannel tracingChannel) {
            return tracingChannel.getDelegate();
        }
        return channel;
    }

    Consumer wrap(Consumer consumer) {
        if (consumer instanceof TracingConsumer) {
            return consumer;
        }
        return new TracingConsumer(consumer, this);
    }

    Publisher<Void> tracePublish(RabbitPublishState publishState, Function<RabbitPublishState, Publisher<Void>> publisherFactory) {
        return tracePublisherOperation(PUBLISH, publishState, publisherFactory);
    }

    Publisher<RabbitConsumerState> tracePublishAndReply(RabbitPublishState publishState, Function<RabbitPublishState, Publisher<RabbitConsumerState>> publisherFactory) {
        return tracePublisherOperation(PUBLISH, publishState, publisherFactory);
    }

    void handleDelivery(Consumer consumer, String consumerTag, @Nullable Envelope envelope, AMQP.@Nullable BasicProperties properties, byte[] body) throws IOException {
        Context parentContext = propagator.extract(Context.root(), properties == null ? null : properties.getHeaders(), new RabbitMQHeadersGetter());
        Span span = tracer.spanBuilder("rabbitmq process")
            .setParent(parentContext)
            .setSpanKind(SpanKind.CONSUMER)
            .startSpan();
        setSpanAttributes(span, "process", envelope == null ? "" : envelope.getExchange(), envelope == null ? "" : envelope.getRoutingKey());
        if (envelope != null) {
            span.setAttribute(DELIVERY_TAG, envelope.getDeliveryTag());
        }
        Context context = parentContext.with(span);
        // Also expose the context through Micronaut's propagated context so that work handed off to an
        // executor (for example a listener declared with @RabbitConnection(executor = "...")) by an
        // executor that propagates the Micronaut context runs with the delivery's trace context.
        PropagatedContext propagatedContext = PropagatedContext.getOrEmpty()
            .plus(new OpenTelemetryPropagationContext(context));
        try (Scope ignored = context.makeCurrent()) {
            propagatedContext.propagateCall(() -> {
                consumer.handleDelivery(consumerTag, envelope, properties, body);
                return null;
            });
        } catch (IOException | RuntimeException e) {
            markFailed(span, e);
            throw e;
        } catch (Exception e) {
            markFailed(span, e);
            throw new IOException(e);
        } finally {
            span.end();
        }
    }

    private <T> Publisher<T> tracePublisherOperation(String operation, RabbitPublishState publishState, Function<RabbitPublishState, Publisher<T>> publisherFactory) {
        return Mono.deferContextual(contextView -> {
            // the parent can be only in the subscriber context, when the publisher is subscribed on another thread
            Context parentContext = OpenTelemetryReactorPropagation.currentContext(contextView);
            Span span = tracer.spanBuilder("rabbitmq " + operation)
                .setParent(parentContext)
                .setSpanKind(SpanKind.PRODUCER)
                .startSpan();
            setSpanAttributes(span, operation, publishState.getExchange(), publishState.getRoutingKey());
            Context context = parentContext.with(span);
            try {
                RabbitPublishState tracedState = injectContext(context, publishState);
                Publisher<T> publisher;
                try (Scope ignored = context.makeCurrent()) {
                    publisher = publisherFactory.apply(tracedState);
                }
                return Mono.from(publisher)
                    .doOnError(error -> markFailed(span, error))
                    .doFinally(signalType -> span.end());
            } catch (RuntimeException e) {
                markFailed(span, e);
                span.end();
                throw e;
            }
        });
    }

    private RabbitPublishState injectContext(Context context, RabbitPublishState publishState) {
        Map<String, Object> headers = publishState.getProperties().getHeaders() == null
            ? new HashMap<>()
            : new HashMap<>(publishState.getProperties().getHeaders());
        // forwarded headers can carry the propagation fields of another trace, which the injection below does not
        // replace when the context has no value for them (tracestate or baggage, for example)
        propagator.fields().forEach(headers::remove);
        propagator.inject(context, headers, new RabbitMQHeadersSetter());
        AMQP.BasicProperties properties = publishState.getProperties().builder()
            .headers(headers)
            .build();
        return new RabbitPublishState(
            publishState.getExchange(),
            publishState.getRoutingKey(),
            publishState.getMandatory(),
            properties,
            publishState.getBody()
        );
    }

    private static void setSpanAttributes(Span span, String operation, @Nullable String exchange, @Nullable String routingKey) {
        span.setAttribute(MESSAGING_SYSTEM, "rabbitmq");
        span.setAttribute(MESSAGING_OPERATION, operation);
        span.setAttribute(MESSAGING_OPERATION_NAME, operation);
        span.setAttribute(MESSAGING_OPERATION_TYPE, operationType(operation));
        String destination = destination(exchange, routingKey);
        if (!destination.isEmpty()) {
            span.setAttribute(DESTINATION, destination);
        }
        if (exchange != null && !exchange.isEmpty()) {
            span.setAttribute(EXCHANGE, exchange);
        }
        if (routingKey != null && !routingKey.isEmpty()) {
            span.setAttribute(ROUTING_KEY, routingKey);
        }
    }

    private static void markFailed(Span span, Throwable error) {
        span.recordException(error);
        span.setAttribute(ERROR_TYPE, error.getClass().getName());
        span.setStatus(StatusCode.ERROR);
    }

    private static String operationType(String operation) {
        return PUBLISH.equals(operation) ? "send" : operation;
    }

    private static String destination(@Nullable String exchange, @Nullable String routingKey) {
        if (exchange != null && !exchange.isEmpty() && routingKey != null && !routingKey.isEmpty()) {
            return exchange + ":" + routingKey;
        }
        if (exchange != null && !exchange.isEmpty()) {
            return exchange;
        }
        if (routingKey != null && !routingKey.isEmpty()) {
            return routingKey;
        }
        return "amq.default";
    }

    interface TracingChannel {
        Channel getDelegate();
    }
}
