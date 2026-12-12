package io.micronaut.tracing.opentelemetry.instrument.http.server

import io.micronaut.core.propagation.MutablePropagatedContext
import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpResponse
import io.micronaut.http.MutableHttpResponse
import io.micronaut.http.filter.ServerFilterChain
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.context.Context
import io.opentelemetry.context.ContextKey
import io.opentelemetry.instrumentation.api.instrumenter.Instrumenter
import io.opentelemetry.instrumentation.api.instrumenter.OperationListener
import io.opentelemetry.instrumentation.api.instrumenter.SpanNameExtractor
import reactor.core.Disposable
import reactor.core.publisher.Sinks
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import spock.lang.Specification

import java.time.Duration
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class OpenTelemetryServerFilterSpec extends Specification {

    private static final ContextKey<String> SPAN = ContextKey.named('span')

    Instrumenter<HttpRequest<?>, Object> instrumenter = Mock()
    ServerFilterChain chain = Mock()
    OpenTelemetryServerFilter filter = new OpenTelemetryServerFilter(null, instrumenter)

    void 'ends the server span when the request is cancelled before a response'() {
        given:
        HttpRequest<Object> request = HttpRequest.GET('/test')
        Context spanContext = Context.root().with(SPAN, 'first')

        when:
        Mono.from(filter.doFilter(request, chain)).subscribe().dispose()

        then:
        1 * instrumenter.shouldStart(_, request) >> true
        1 * instrumenter.start(_, request) >> spanContext
        1 * chain.proceed(request) >> Mono.never()
        1 * instrumenter.end({ it.get(SPAN) == 'first' }, request, null, null)
        spanState(request).isEnded()

        when: 'the response filters run anyway'
        new OpenTelemetryServerResponseFilter(instrumenter).finishResponse(request, HttpResponse.ok(), MutablePropagatedContext.of(PropagatedContext.empty()))

        then: 'the span is not ended twice'
        0 * instrumenter.end(_, _, _, _)
    }

    void 'does not end the server span on cancel when it is already finished'() {
        given:
        HttpRequest<Object> request = HttpRequest.GET('/test')
        Context spanContext = Context.root().with(SPAN, 'first')

        when:
        Mono.from(filter.doFilter(request, chain)).subscribe().dispose()

        then:
        1 * instrumenter.shouldStart(_, request) >> true
        1 * instrumenter.start(_, request) >> spanContext
        1 * chain.proceed(request) >> {
            spanState(request).tryEnd()
            Mono.never()
        }
        0 * instrumenter.end(_, _, _, _)
    }

    void 'does not end the server span on cancel after the response was emitted'() {
        given:
        HttpRequest<Object> request = HttpRequest.GET('/test')
        MutableHttpResponse<Object> response = HttpResponse.ok()
        Context spanContext = Context.root().with(SPAN, 'first')

        when: 'downstream cancels after receiving the response, before the response filters ran'
        Flux.from(filter.doFilter(request, chain)).take(1).blockLast(Duration.ofSeconds(3))

        then:
        1 * instrumenter.shouldStart(_, request) >> true
        1 * instrumenter.start(_, request) >> spanContext
        1 * chain.proceed(request) >> Mono.just(response)
        0 * instrumenter.end(_, _, _, _)

        when:
        new OpenTelemetryServerResponseFilter(instrumenter).finishResponse(request, response, MutablePropagatedContext.of(PropagatedContext.empty()))

        then:
        1 * instrumenter.end({ it.get(SPAN) == 'first' }, request, response, null)
    }

    void 'a span started when the filter runs again for the same request is finished'() {
        given:
        HttpRequest<Object> request = HttpRequest.GET('/test')
        MutableHttpResponse<Object> response = HttpResponse.ok()
        Context first = Context.root().with(SPAN, 'first')
        Context second = Context.root().with(SPAN, 'second')
        def error = new IllegalStateException('boom')

        when: 'the first pass fails'
        Mono.from(filter.doFilter(request, chain)).onErrorResume { Mono.empty() }.block()

        then:
        1 * instrumenter.shouldStart(_, request) >> true
        1 * instrumenter.start(_, request) >> first
        1 * chain.proceed(request) >> Mono.error(error)
        1 * instrumenter.end({ it.get(SPAN) == 'first' }, request, null, error)
        spanState(request).isEnded()

        when: 'the filter runs again for the same request'
        Mono.from(filter.doFilter(request, chain)).block()

        then: 'a new span is started and it is not marked as finished'
        1 * instrumenter.shouldStart(_, request) >> true
        1 * instrumenter.start(_, request) >> second
        1 * chain.proceed(request) >> Mono.just(response)
        !spanState(request).isEnded()

        when:
        new OpenTelemetryServerResponseFilter(instrumenter).finishResponse(request, response, MutablePropagatedContext.of(PropagatedContext.empty()))

        then: 'the response filter ends the new span'
        1 * instrumenter.end({ it.get(SPAN) == 'second' }, request, response, null)
    }

    void 'the response filter finds the span in the propagated context when the request was replaced'() {
        given:
        HttpRequest<Object> request = HttpRequest.GET('/test')
        HttpRequest<Object> replacement = HttpRequest.GET('/test')
        MutableHttpResponse<Object> response = HttpResponse.ok()
        ServerSpanState span = new ServerSpanState(Context.root().with(SPAN, 'first'))
        request.setAttribute(ServerSpanState.ATTRIBUTE, span)

        when:
        new OpenTelemetryServerResponseFilter(instrumenter).finishResponse(replacement, response, MutablePropagatedContext.of(PropagatedContext.empty().plus(span)))

        then:
        1 * instrumenter.end(span.context(), replacement, response, null)
        span.isEnded()
    }

    void 'a cancellation racing with an error ends the server span once'() {
        given:
        AtomicInteger ends = new AtomicInteger()
        Instrumenter<HttpRequest<?>, Object> realInstrumenter = Instrumenter.<HttpRequest<?>, Object> builder(OpenTelemetry.noop(), 'test', { 'span' } as SpanNameExtractor<HttpRequest<?>>)
            .addOperationListener(new OperationListener() {
                @Override
                Context onStart(Context context, Attributes startAttributes, long startNanos) {
                    context
                }

                @Override
                void onEnd(Context context, Attributes endAttributes, long endNanos) {
                    ends.incrementAndGet()
                }
            })
            .buildInstrumenter()
        OpenTelemetryServerFilter realFilter = new OpenTelemetryServerFilter(null, realInstrumenter)
        int iterations = 5000
        ExecutorService executor = Executors.newFixedThreadPool(2)

        when:
        for (int i = 0; i < iterations; i++) {
            Sinks.One<MutableHttpResponse<?>> sink = Sinks.one()
            ServerFilterChain racingChain = { HttpRequest<?> r -> sink.asMono() } as ServerFilterChain
            Disposable subscription = Mono.from(realFilter.doFilter(HttpRequest.GET('/test'), racingChain)).subscribe({}, {})
            CyclicBarrier barrier = new CyclicBarrier(2)
            def error = executor.submit { barrier.await(); sink.tryEmitError(new IllegalStateException('boom')) }
            def cancel = executor.submit { barrier.await(); subscription.dispose() }
            error.get(10, TimeUnit.SECONDS)
            cancel.get(10, TimeUnit.SECONDS)
        }

        then:
        ends.get() == iterations

        cleanup:
        executor.shutdownNow()
    }

    private static ServerSpanState spanState(HttpRequest<?> request) {
        request.getAttribute(ServerSpanState.ATTRIBUTE, ServerSpanState).orElseThrow()
    }
}
