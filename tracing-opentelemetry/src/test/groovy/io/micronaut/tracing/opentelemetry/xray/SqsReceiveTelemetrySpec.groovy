package io.micronaut.tracing.opentelemetry.xray

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Primary
import io.micronaut.context.annotation.Replaces
import io.micronaut.context.annotation.Requires
import io.micronaut.tracing.opentelemetry.DefaultOpenTelemetryFactory
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.data.SpanData
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import jakarta.inject.Singleton
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider
import software.amazon.awssdk.http.AbortableInputStream
import software.amazon.awssdk.http.ExecutableHttpRequest
import software.amazon.awssdk.http.HttpExecuteRequest
import software.amazon.awssdk.http.HttpExecuteResponse
import software.amazon.awssdk.http.SdkHttpClient
import software.amazon.awssdk.http.SdkHttpResponse
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.sqs.SqsClient
import software.amazon.awssdk.services.sqs.SqsClientBuilder
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse
import spock.lang.Specification

/**
 * Receives a message through an SQS client instrumented the way an application gets it: the execution interceptor
 * added to its builder bean, and the client bean wrapped.
 */
class SqsReceiveTelemetrySpec extends Specification {

    private static final InMemorySpanExporter EXPORTER = InMemorySpanExporter.create()
    private static final String QUEUE_URL = 'https://sqs.us-east-1.amazonaws.com/123456789012/orders'

    void "receive telemetry #description receive and process spans for the received messages"() {
        given:
        EXPORTER.reset()
        ApplicationContext context = ApplicationContext.run([
                'spec.name'                                                           : 'SqsReceiveTelemetrySpec',
                'otel.instrumentation.messaging.experimental.receive-telemetry.enabled': enabled
        ])

        when:
        SqsClient client = context.getBean(SqsClient)
        client.sendMessage { it.queueUrl(QUEUE_URL).messageBody('hello') }
        ReceiveMessageResponse response = client.receiveMessage { it.queueUrl(QUEUE_URL) }

        then:
        response.messages()*.body() == ['hello']

        and: 'the client is instrumented either way'
        spans(SpanKind.PRODUCER)*.name == ['orders publish']

        and: 'reading the messages of the wrapped client processes them'
        spans(SpanKind.CONSUMER)*.name == consumerSpans

        cleanup:
        context?.close()

        where:
        enabled | consumerSpans
        true    | ['orders receive', 'orders process']
        false   | []

        description = enabled ? 'produces' : 'disabled produces no'
    }

    private static List<SpanData> spans(SpanKind kind) {
        EXPORTER.finishedSpanItems.findAll { it.kind == kind }
    }

    @Factory
    @Requires(property = 'spec.name', value = 'SqsReceiveTelemetrySpec')
    @Replaces(factory = DefaultOpenTelemetryFactory)
    static class ClientFactory {

        @Singleton
        @Primary
        OpenTelemetry openTelemetry() {
            OpenTelemetrySdk.builder()
                    .setTracerProvider(SdkTracerProvider.builder()
                            .addSpanProcessor(SimpleSpanProcessor.create(EXPORTER))
                            .build())
                    .build()
        }

        @Singleton
        SqsClientBuilder sqsClientBuilder() {
            SqsClient.builder()
                    .region(Region.US_EAST_1)
                    .credentialsProvider(AnonymousCredentialsProvider.create())
                    .httpClient(new ReceiveHttpClient())
        }

        @Singleton
        SqsClient sqsClient(SqsClientBuilder builder) {
            builder.build()
        }
    }

    /**
     * Answers a send, and a receive of one message.
     */
    static class ReceiveHttpClient implements SdkHttpClient {

        private static final String RECEIVE_RESPONSE = '''{"Messages":[{"MessageId":"1","ReceiptHandle":"r1",
            "MD5OfBody":"5d41402abc4b2a76b9719d911017c592","Body":"hello"}]}'''
        private static final String SEND_RESPONSE = '{"MessageId":"1","MD5OfMessageBody":"5d41402abc4b2a76b9719d911017c592"}'

        @Override
        ExecutableHttpRequest prepareRequest(HttpExecuteRequest request) {
            String target = request.httpRequest().firstMatchingHeader('X-Amz-Target').orElse('')
            byte[] body = (target.endsWith('.SendMessage') ? SEND_RESPONSE : RECEIVE_RESPONSE).bytes
            new ExecutableHttpRequest() {
                @Override
                HttpExecuteResponse call() {
                    HttpExecuteResponse.builder()
                            .response(SdkHttpResponse.builder()
                                    .statusCode(200)
                                    .putHeader('Content-Type', 'application/x-amz-json-1.0')
                                    .build())
                            .responseBody(AbortableInputStream.create(new ByteArrayInputStream(body)))
                            .build()
                }

                @Override
                void abort() {
                }
            }
        }

        @Override
        void close() {
        }
    }
}
