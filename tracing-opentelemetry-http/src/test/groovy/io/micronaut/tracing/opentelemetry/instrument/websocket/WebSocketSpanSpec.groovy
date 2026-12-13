package io.micronaut.tracing.opentelemetry.instrument.websocket

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.runtime.server.EmbeddedServer
import io.micronaut.scheduling.annotation.Async
import io.micronaut.tracing.annotation.NewSpan
import io.micronaut.tracing.opentelemetry.annotation.WebSocketSpan
import io.micronaut.tracing.opentelemetry.test.TestSpans
import io.micronaut.websocket.WebSocketClient
import io.micronaut.websocket.WebSocketPongMessage
import io.micronaut.websocket.WebSocketSession
import io.micronaut.websocket.annotation.ClientWebSocket
import io.micronaut.websocket.annotation.OnClose
import io.micronaut.websocket.annotation.OnError
import io.micronaut.websocket.annotation.OnMessage
import io.micronaut.websocket.annotation.OnOpen
import io.micronaut.websocket.annotation.ServerWebSocket
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.sdk.trace.data.SpanData
import io.opentelemetry.semconv.CodeAttributes
import io.opentelemetry.semconv.ExceptionAttributes
import io.opentelemetry.api.trace.Span
import jakarta.inject.Singleton
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.util.concurrent.BlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class WebSocketSpanSpec extends Specification {

    private static final String SPEC_NAME = 'WebSocketSpanSpec'
    private static final String SERVER = EchoServer.name
    private static final String CLIENT = EchoClient.name

    @AutoCleanup
    ApplicationContext context

    @AutoCleanup
    WebSocketClient webSocketClient

    TestSpans spans

    Map<String, Object> configuration() {
        [
            'spec.name'           : SPEC_NAME,
            'otel.register.global': false
        ]
    }

    protected void start(Map<String, Object> properties = [:]) {
        context = ApplicationContext.run(configuration() + properties)
        EmbeddedServer server = context.getBean(EmbeddedServer).start()
        webSocketClient = context.createBean(WebSocketClient, server.URI)
        spans = context.getBean(TestSpans)
    }

    private EchoClient connect() {
        Flux.from(webSocketClient.connect(EchoClient, '/echo/lobby')).blockFirst()
    }

    private SpanData span(String name, String declaringType) {
        new PollingConditions(timeout: 10).eventually {
            assert matching(name, declaringType).size() == 1
        }
        matching(name, declaringType)[0]
    }

    private List<SpanData> matching(String name, String declaringType) {
        spans.finishedSpans().findAll {
            it.name == name && it.attributes.get(CodeAttributes.CODE_FUNCTION_NAME)?.startsWith(declaringType + '.')
        }
    }

    void 'the WebSocket handlers of the server and the client are traced'() {
        given:
        start()

        when:
        EchoClient client = connect()
        client.send('hello')

        then:
        client.replies.poll(10, TimeUnit.SECONDS) == 'hello'

        when:
        client.close()
        new PollingConditions(timeout: 10).eventually {
            assert spans.spansOfKind(SpanKind.SERVER).size() == 1
        }
        SpanData upgrade = spans.spansOfKind(SpanKind.SERVER)[0]
        SpanData open = span('OPEN /echo/{room}', SERVER)
        SpanData message = span('MESSAGE /echo/{room}', SERVER)
        SpanData close = span('CLOSE /echo/{room}', SERVER)
        SpanData clientMessage = span('MESSAGE /echo/{room}', CLIENT)

        then: 'the open span is a child of the upgrade request span'
        context.getBean(OpenTelemetryWebSocketConfig).enabled
        open.kind == SpanKind.INTERNAL
        open.traceId == upgrade.traceId
        open.parentSpanId == upgrade.spanId
        open.attributes.get(CodeAttributes.CODE_FUNCTION_NAME) == SERVER + '.onOpen'
        open.attributes.get(WebSocketSpanInterceptor.EVENT) == 'open'
        open.instrumentationScopeInfo.name == 'io.micronaut.websocket'

        and: 'the other handlers start new traces, linked to the upgrade request span'
        [message, close].every { !it.parentSpanContext.valid }
        [message, close].every { it.links*.spanContext*.spanId == [upgrade.spanId] }
        message.attributes.get(WebSocketSpanInterceptor.EVENT) == 'message'
        close.attributes.get(WebSocketSpanInterceptor.EVENT) == 'close'
        message.status.statusCode == StatusCode.UNSET

        and: 'the message handler ran with its span current'
        context.getBean(EchoServer).messageSpanId == message.spanId

        and: 'the session id is an attribute of the spans of the server session'
        String sessionId = open.attributes.get(WebSocketSpanInterceptor.SESSION_ID)
        sessionId
        message.attributes.get(WebSocketSpanInterceptor.SESSION_ID) == sessionId
        close.attributes.get(WebSocketSpanInterceptor.SESSION_ID) == sessionId

        and: 'the client handler span is a root span, without the session parameter'
        !clientMessage.parentSpanContext.valid
        clientMessage.links.isEmpty()
        clientMessage.kind == SpanKind.INTERNAL
        clientMessage.attributes.get(CodeAttributes.CODE_FUNCTION_NAME) == CLIENT + '.onMessage'
        clientMessage.attributes.get(WebSocketSpanInterceptor.SESSION_ID) == null
    }

    void 'a failing handler has the error status and the error handler records the exception'() {
        given:
        start()

        when:
        EchoClient client = connect()
        client.send('fail')

        then:
        SpanData message = span('MESSAGE /echo/{room}', SERVER)
        message.status.statusCode == StatusCode.ERROR
        message.events.any { it.name == 'exception' && it.attributes.get(ExceptionAttributes.EXCEPTION_MESSAGE) == 'boom' }

        SpanData error = span('ERROR /echo/{room}', SERVER)
        error.attributes.get(WebSocketSpanInterceptor.EVENT) == 'error'
        error.events.any { it.name == 'exception' && it.attributes.get(ExceptionAttributes.EXCEPTION_MESSAGE) == 'boom' }
        error.status.statusCode == StatusCode.UNSET

        cleanup:
        client?.close()
    }

    void 'the publisher of a reactive handler is subscribed with the span of the handler'() {
        given:
        start()
        ReactiveServer server = context.getBean(ReactiveServer)

        when:
        EchoClient client = Flux.from(webSocketClient.connect(EchoClient, '/reactive/lobby')).blockFirst()
        client.send('hello')

        then:
        client.replies.poll(10, TimeUnit.SECONDS) == 'hello'

        when:
        SpanData message = span('MESSAGE /reactive/{room}', ReactiveServer.name)
        client.close()

        then: 'the deferred body ran with the span of the handler current'
        server.subscribedSpanId == message.spanId
    }

    void 'the WebSocket handlers are not traced when disabled with #value'() {
        given:
        start('tracing.opentelemetry.websocket.enabled': value)

        when:
        EchoClient client = connect()
        client.send('hello')

        then:
        !context.findBean(WebSocketSpanInterceptor).present
        !context.getBean(OpenTelemetryWebSocketConfig).enabled
        client.replies.poll(10, TimeUnit.SECONDS) == 'hello'

        when:
        client.close()

        then:
        new PollingConditions(timeout: 10).eventually {
            assert context.getBean(EchoServer).closed
        }
        spans.finishedSpans().every { it.instrumentationScopeInfo.name != 'io.micronaut.websocket' }
        spans.spansOfKind(SpanKind.SERVER).size() == 1

        where: 'the string values come from a string property source, as an environment variable does'
        value << [false, 'false', 'FALSE']
    }

    void 'the span of an @Async void handler ends on the thread that runs it, with the exception it throws there'() {
        given:
        start()
        AsyncServer server = context.getBean(AsyncServer)

        when:
        EchoClient client = Flux.from(webSocketClient.connect(EchoClient, '/async/lobby')).blockFirst()
        client.send('hello')

        then: 'the span was current while the handler ran, and ended after the work of the handler'
        client.replies.poll(10, TimeUnit.SECONDS) == 'hello'
        SpanData message = span('MESSAGE /async/{room}', AsyncServer.name)
        server.runningSpanId == message.spanId
        message.endEpochNanos >= server.workDoneNanos
        message.status.statusCode == StatusCode.UNSET

        when:
        spans.reset()
        client.send('fail')

        then: 'the exception thrown after the dispatch is recorded'
        SpanData failed = span('MESSAGE /async/{room}', AsyncServer.name)
        failed.status.statusCode == StatusCode.ERROR
        failed.events.findAll { it.name == 'exception' }*.attributes*.get(ExceptionAttributes.EXCEPTION_MESSAGE) == ['async boom']

        cleanup:
        client?.close()
    }

    void 'an @NewSpan span of an @Async void handler stays current on the thread that runs it'() {
        given:
        start()
        AsyncNewSpanServer server = context.getBean(AsyncNewSpanServer)

        when:
        EchoClient client = Flux.from(webSocketClient.connect(EchoClient, '/async-new-span/lobby')).blockFirst()
        client.send('hello')

        then: 'the handler runs in the @NewSpan span, a child of the span of the message, not in the span of the message'
        client.replies.poll(10, TimeUnit.SECONDS) == 'hello'
        SpanData message = span('MESSAGE /async-new-span/{room}', AsyncNewSpanServer.name)
        new PollingConditions(timeout: 10).eventually {
            assert spans.finishedSpans().find { it.name.endsWith('#async-work') }
        }
        SpanData work = spans.finishedSpans().find { it.name.endsWith('#async-work') }
        work.parentSpanId == message.spanId
        server.runningSpanId == work.spanId

        cleanup:
        client?.close()
    }

    void 'an @Async CompletionStage handler on an executor that does not propagate the context runs in its span'() {
        given:
        start([
            'micronaut.executors.ws-worker.type'             : 'fixed',
            'micronaut.executors.ws-worker.number-of-threads': 1,
            'micronaut.executors.ws-worker.propagate-context': false
        ])

        AsyncFutureServer server = context.getBean(AsyncFutureServer)

        when:
        EchoClient client = Flux.from(webSocketClient.connect(EchoClient, '/async-future/lobby')).blockFirst()
        client.send('hello')

        then: 'the handler returned its stage, which is still pending: the span of the message has not ended'
        client.replies.poll(10, TimeUnit.SECONDS) == 'hello'
        new PollingConditions(timeout: 10).eventually {
            assert spans.finishedSpans().find { it.name == 'future-work' }
            assert server.returned
        }
        matching('MESSAGE /async-future/{room}', AsyncFutureServer.name).isEmpty()

        when:
        server.stage.complete('done')

        then: 'the span of the message ends when the stage completes, and is the parent of the span started in the handler'
        SpanData message = span('MESSAGE /async-future/{room}', AsyncFutureServer.name)
        SpanData work = spans.finishedSpans().find { it.name == 'future-work' }
        work.traceId == message.traceId
        work.parentSpanId == message.spanId

        cleanup:
        client?.close()
    }

    void 'the Flux and CompletionStage results of the handlers end the spans when they complete'() {
        given:
        start()

        when:
        EchoClient fluxClient = Flux.from(webSocketClient.connect(EchoClient, '/flux/lobby')).blockFirst()
        fluxClient.send('hello')
        EchoClient futureClient = Flux.from(webSocketClient.connect(EchoClient, '/future/lobby')).blockFirst()
        futureClient.send('hello')

        then:
        fluxClient.replies.poll(10, TimeUnit.SECONDS) == 'hello'
        futureClient.replies.poll(10, TimeUnit.SECONDS) == 'hello'

        when:
        SpanData flux = span('MESSAGE /flux/{room}', FluxServer.name)
        SpanData future = span('MESSAGE /future/{room}', FutureServer.name)

        then:
        flux.status.statusCode == StatusCode.UNSET
        flux.attributes.get(WebSocketSpanInterceptor.EVENT) == 'message'
        flux.attributes.get(WebSocketSpanInterceptor.SESSION_ID)
        future.status.statusCode == StatusCode.UNSET
        future.attributes.get(WebSocketSpanInterceptor.EVENT) == 'message'

        cleanup:
        fluxClient?.close()
        futureClient?.close()
    }

    void 'the CompletionStage of a handler is returned as is, so cancelling it cancels the handler work and ends the span'() {
        given:
        start()
        PendingServer server = context.getBean(PendingServer)

        when:
        CompletionStage<String> returned = server.onMessage('lobby', 'hello', null)

        then:
        returned.is(server.pending)

        when:
        returned.toCompletableFuture().cancel(true)

        then:
        server.pending.cancelled
        SpanData message = span('MESSAGE /pending/{room}', PendingServer.name)
        message.status.statusCode == StatusCode.ERROR
    }

    void 'the single value of a Mono handler completes without cancelling the source'() {
        given:
        start()
        SingleServer server = context.getBean(SingleServer)

        when:
        String value = server.onMessage('lobby', 'hello', null).block()

        then:
        value == 'hello'
        server.succeeded
        !server.cancelled
        SpanData message = span('MESSAGE /single/{room}', SingleServer.name)
        message.status.statusCode == StatusCode.UNSET
    }

    void 'a reactive handler that throws or fails has the error status'() {
        given:
        start()

        when:
        EchoClient fluxClient = Flux.from(webSocketClient.connect(EchoClient, '/flux/lobby')).blockFirst()
        fluxClient.send('fail')
        EchoClient futureClient = Flux.from(webSocketClient.connect(EchoClient, '/future/lobby')).blockFirst()
        futureClient.send('fail')

        then: 'the handler returning a Flux threw before returning it'
        SpanData flux = span('MESSAGE /flux/{room}', FluxServer.name)
        flux.status.statusCode == StatusCode.ERROR
        flux.events.any { it.name == 'exception' && it.attributes.get(ExceptionAttributes.EXCEPTION_MESSAGE) == 'flux boom' }

        and: 'the CompletionStage returned by the handler failed'
        SpanData future = span('MESSAGE /future/{room}', FutureServer.name)
        future.status.statusCode == StatusCode.ERROR
        future.events.any { it.name == 'exception' && it.attributes.get(ExceptionAttributes.EXCEPTION_MESSAGE) == 'future boom' }

        cleanup:
        fluxClient?.close()
        futureClient?.close()
    }

    void 'a pong handler is traced with the pong event'() {
        given:
        start()

        when: 'the server pings the client on open, the client replies with a pong'
        EchoClient client = Flux.from(webSocketClient.connect(EchoClient, '/pong/lobby')).blockFirst()
        SpanData pong = span('PONG /pong/{room}', PongServer.name)

        then:
        pong.attributes.get(WebSocketSpanInterceptor.EVENT) == 'pong'
        pong.attributes.get(CodeAttributes.CODE_FUNCTION_NAME) == PongServer.name + '.onPong'
        pong.attributes.get(WebSocketSpanInterceptor.SESSION_ID)
        context.getBean(PongServer).pongs.get() >= 1

        cleanup:
        client?.close()
    }

    void 'the handlers of a server session whose upgrade request is not traced are root spans'() {
        given:
        start('otel.exclusions[0]': '/echo/.*')

        when:
        EchoClient client = connect()
        client.send('hello')

        then:
        client.replies.poll(10, TimeUnit.SECONDS) == 'hello'

        when:
        SpanData open = span('OPEN /echo/{room}', SERVER)
        SpanData message = span('MESSAGE /echo/{room}', SERVER)

        then:
        spans.spansOfKind(SpanKind.SERVER).isEmpty()
        !open.parentSpanContext.valid
        open.links.isEmpty()
        !message.parentSpanContext.valid
        message.links.isEmpty()

        cleanup:
        client?.close()
    }

    void 'a method bound to the interceptor that is not a WebSocket handler is not traced'() {
        given:
        start()

        when:
        String result = context.getBean(NotAHandler).call()

        then:
        result == 'called'
        spans.finishedSpans().every { it.instrumentationScopeInfo.name != 'io.micronaut.websocket' }
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @ServerWebSocket('/echo/{room}')
    static class EchoServer {

        volatile boolean closed
        volatile String messageSpanId

        @OnOpen
        void onOpen(String room, WebSocketSession session) {
        }

        @OnMessage
        void onMessage(String room, String message, WebSocketSession session) {
            messageSpanId = Span.current().spanContext.spanId
            if (message == 'fail') {
                throw new IllegalStateException('boom')
            }
            session.sendSync(message)
        }

        @OnClose
        void onClose(String room, WebSocketSession session) {
            closed = true
        }

        @OnError
        void onError(String room, WebSocketSession session, Throwable error) {
        }
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @ServerWebSocket('/reactive/{room}')
    static class ReactiveServer {

        volatile String subscribedSpanId

        @OnMessage
        Mono<String> onMessage(String room, String message, WebSocketSession session) {
            Mono.defer {
                subscribedSpanId = Span.current().spanContext.spanId
                Mono.from(session.send(message))
            }
        }
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @ServerWebSocket('/async/{room}')
    static class AsyncServer {

        volatile String runningSpanId
        volatile long workDoneNanos

        @Async
        @OnMessage
        void onMessage(String room, String message, WebSocketSession session) {
            // the handler runs after its dispatch returned: the work ends after the dispatching thread moved on
            Thread.sleep(200)
            if (message == 'fail') {
                throw new IllegalStateException('async boom')
            }
            runningSpanId = Span.current().spanContext.spanId
            session.sendSync(message)
            workDoneNanos = TimeUnit.MILLISECONDS.toNanos(System.currentTimeMillis())
        }
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @ServerWebSocket('/async-new-span/{room}')
    static class AsyncNewSpanServer {

        volatile String runningSpanId

        @Async
        @NewSpan('async-work')
        @OnMessage
        void onMessage(String room, String message, WebSocketSession session) {
            runningSpanId = Span.current().spanContext.spanId
            session.sendSync(message)
        }
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @ServerWebSocket('/flux/{room}')
    static class FluxServer {

        @OnMessage
        Flux<String> onMessage(String room, String message, WebSocketSession session) {
            if (message == 'fail') {
                throw new IllegalStateException('flux boom')
            }
            Flux.from(session.send(message))
        }
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @ServerWebSocket('/async-future/{room}')
    static class AsyncFutureServer {

        private final OpenTelemetry openTelemetry

        AsyncFutureServer(OpenTelemetry openTelemetry) {
            this.openTelemetry = openTelemetry
        }

        final CompletableFuture<String> stage = new CompletableFuture<>()
        volatile boolean returned

        @Async('ws-worker')
        @OnMessage
        CompletionStage<String> onMessage(String room, String message, WebSocketSession session) {
            openTelemetry.getTracer('spec').spanBuilder('future-work').startSpan().end()
            session.sendSync(message)
            returned = true
            // completed by the test
            stage
        }
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @ServerWebSocket('/future/{room}')
    static class FutureServer {

        @OnMessage
        CompletionStage<String> onMessage(String room, String message, WebSocketSession session) {
            if (message == 'fail') {
                return CompletableFuture.failedFuture(new IllegalStateException('future boom'))
            }
            session.sendAsync(message)
        }
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @ServerWebSocket('/pending/{room}')
    static class PendingServer {

        final CompletableFuture<String> pending = new CompletableFuture<>()

        @OnMessage
        CompletionStage<String> onMessage(String room, String message, WebSocketSession session) {
            pending
        }
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @ServerWebSocket('/single/{room}')
    static class SingleServer {

        volatile boolean succeeded
        volatile boolean cancelled

        @OnMessage
        Mono<String> onMessage(String room, String message, WebSocketSession session) {
            Mono.just(message)
                .doOnSuccess { succeeded = true }
                .doOnCancel { cancelled = true }
        }
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @ServerWebSocket('/pong/{room}')
    static class PongServer {

        final AtomicInteger pongs = new AtomicInteger()

        @OnOpen
        void onOpen(String room, WebSocketSession session) {
            session.sendPingAsync('ping'.bytes)
        }

        @OnMessage
        void onMessage(String room, String message, WebSocketSession session) {
            session.sendSync(message)
        }

        @OnMessage
        void onPong(WebSocketPongMessage pong, WebSocketSession session) {
            pongs.incrementAndGet()
        }
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @Singleton
    static class NotAHandler {

        @WebSocketSpan
        String call() {
            'called'
        }
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @ClientWebSocket('/echo/{room}')
    static abstract class EchoClient implements AutoCloseable {

        final BlockingQueue<String> replies = new LinkedBlockingQueue<>()

        @OnMessage
        void onMessage(String message) {
            replies.add(message)
        }

        abstract void send(String message)
    }
}
