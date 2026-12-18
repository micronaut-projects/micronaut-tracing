package io.micronaut.tracing.opentelemetry.instrument.http.server

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.core.io.Writable
import io.micronaut.core.order.Ordered
import io.micronaut.http.HttpRequest as MicronautHttpRequest
import io.micronaut.http.HttpRequestWrapper
import io.micronaut.http.HttpResponse
import io.micronaut.http.MediaType
import io.micronaut.http.MutableHttpResponse
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Error
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.RequestFilter
import io.micronaut.http.annotation.ResponseFilter
import io.micronaut.http.annotation.ServerFilter
import io.micronaut.http.filter.ServerFilterPhase
import io.micronaut.http.sse.Event
import io.micronaut.runtime.server.EmbeddedServer
import io.micronaut.tracing.opentelemetry.test.TestSpans
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.semconv.HttpAttributes
import reactor.core.publisher.Flux
import reactor.core.publisher.Sinks
import spock.lang.AutoCleanup
import spock.lang.Issue
import spock.lang.Specification

import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse.BodyHandlers
import java.time.Duration

@Issue('https://github.com/micronaut-projects/micronaut-tracing/issues/987')
class OpenTelemetryStreamedResponseSpec extends Specification {
    private static final String SPEC_NAME = 'OpenTelemetryStreamedResponseSpec'

    @AutoCleanup
    EmbeddedServer server = ApplicationContext.run(EmbeddedServer, [
        'spec.name': SPEC_NAME,
        'otel.register.global': false
    ])
    @AutoCleanup
    HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()
    TestSpans spans = server.applicationContext.getBean(TestSpans)

    void 'the server span records attributes through the last SSE event on #path'() {
        when:
        def response = client.send(request(path), BodyHandlers.ofString())

        then:
        response.statusCode() == 200
        response.body().readLines().findAll { it } == ['data: event-0', 'data: event-1', 'data: event-2']
        def finished = spans.awaitSpans(1)
        finished*.kind == [SpanKind.SERVER]
        finished[0].attributes.get(AttributeKey.longKey('last.event')) == 2L

        where:
        path << ['/stream', '/stream/wrapped']
    }

    void 'the server span records the status of the streamed error response sent to the client'() {
        when:
        def response = client.send(request('/stream/failed'), BodyHandlers.ofString())

        then:
        response.statusCode() == 500
        response.body().contains('data: error response')
        def finished = spans.awaitSpans(1)
        finished*.kind == [SpanKind.SERVER]
        finished[0].attributes.get(HttpAttributes.HTTP_RESPONSE_STATUS_CODE) == response.statusCode()
        finished[0].status.statusCode == StatusCode.ERROR
    }

    void 'the server span ends when an open stream terminates by #termination'() {
        given: 'the client has received the response headers while the publisher is still open'
        def response = client.send(request('/stream/open'), BodyHandlers.ofInputStream())
        def body = response.body()
        def gate = server.applicationContext.getBean(StreamController).gate

        expect:
        response.statusCode() == 200
        spans.finishedSpans().empty

        when:
        if (disconnect) {
            body.close()
        } else {
            gate.tryEmitError(new IllegalStateException('stream failed'))
        }

        then:
        def finished = spans.awaitSpans(1)
        finished*.kind == [SpanKind.SERVER]
        finished[0].status.statusCode == StatusCode.ERROR
        finished[0].events.any { it.name == 'exception' &&
            (disconnect || it.attributes.get(AttributeKey.stringKey('exception.message')) == 'stream failed') }

        cleanup:
        body?.close()
        gate?.tryEmitEmpty()

        where:
        termination         | disconnect
        'a publisher error' | false
        'client disconnect' | true
    }

    private HttpRequest request(String path) {
        HttpRequest.newBuilder(server.URI.resolve(path)).timeout(Duration.ofSeconds(10)).build()
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @ServerFilter('/stream')
    static class BeforeTracingFilter implements Ordered {
        @Override
        int getOrder() {
            ServerFilterPhase.TRACING.before()
        }

        @RequestFilter('/wrapped')
        MicronautHttpRequest<?> wrap(MicronautHttpRequest<?> request) {
            new HttpRequestWrapper<>(request)
        }

        @ResponseFilter('/failed')
        void failEncoding(MutableHttpResponse<?> response) {
            // Fail the write after tracing saw the publisher, so Netty runs the response filters
            // again on the streamed response from the error route.
            if (response.code() == 200) {
                response.body({ Writer writer -> throw new IllegalStateException('encoding failed') } as Writable)
                    .contentType(MediaType.TEXT_PLAIN)
            }
        }
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @Controller('/stream')
    static class StreamController {
        final Sinks.Empty<Void> gate = Sinks.empty()

        @Get(uris = ['/', '/wrapped'], produces = MediaType.TEXT_EVENT_STREAM)
        Flux<Event<String>> stream() {
            Span server = Span.current()
            Flux.interval(Duration.ofMillis(100)).take(3).map { i ->
                server.setAttribute('last.event', i.longValue())
                Event.of("event-$i".toString())
            }
        }

        @Get(value = '/open', produces = MediaType.TEXT_EVENT_STREAM)
        Flux<Event<String>> open() {
            Flux.just(Event.of('first')).concatWith(gate.asMono().thenMany(Flux.empty()))
        }

        @Get(value = '/failed', produces = MediaType.TEXT_EVENT_STREAM)
        Flux<Event<String>> failed() {
            Flux.just(Event.of('original response'))
        }

        @Error(Throwable)
        HttpResponse<Flux<Event<String>>> onFailure() {
            HttpResponse.serverError(Flux.just(Event.of('error response'))).contentType(MediaType.TEXT_EVENT_STREAM)
        }
    }
}
