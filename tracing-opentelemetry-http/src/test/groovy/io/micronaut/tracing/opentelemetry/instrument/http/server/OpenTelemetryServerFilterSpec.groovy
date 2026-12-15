package io.micronaut.tracing.opentelemetry.instrument.http.server

import io.micronaut.core.propagation.MutablePropagatedContext
import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus
import io.micronaut.http.MutableHttpResponse
import io.micronaut.http.ServerHttpRequest
import io.micronaut.http.filter.FilterContinuation
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext
import io.micronaut.web.router.RouteAttributes
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.context.Context
import io.opentelemetry.context.ContextKey
import io.opentelemetry.instrumentation.api.instrumenter.Instrumenter
import io.opentelemetry.instrumentation.api.instrumenter.OperationListener
import io.opentelemetry.instrumentation.api.instrumenter.SpanNameExtractor
import org.reactivestreams.Publisher
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import reactor.core.publisher.Sinks
import reactor.core.Disposable
import spock.lang.Specification

import java.time.Duration
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.Consumer

class OpenTelemetryServerFilterSpec extends Specification {

    private static final ContextKey<String> SPAN = ContextKey.named('span')

    Instrumenter<HttpRequest<?>, Object> instrumenter = Mock()
    OpenTelemetryServerFilter filter = new OpenTelemetryServerFilter(null, instrumenter)

    void 'ends a streamed response immediately when completion callbacks are unavailable'() {
        given:
        ServerHttpRequest<?> request = Mock()
        def span = new OpenTelemetryServerFilter.ServerSpan(instrumenter, request, Context.root())
        def response = HttpResponse.ok(Flux.never())

        when:
        span.end(request, response)

        then:
        1 * request.whenResponseCompleted(_) >> false
        1 * instrumenter.end(Context.root(), request, response, null)
    }

    void 'one completion callback uses the effective request and response from the last filter pass'() {
        given:
        ServerHttpRequest<?> request = Mock()
        def span = new OpenTelemetryServerFilter.ServerSpan(instrumenter, request, Context.root())
        def replacement = HttpRequest.GET('/replacement')
        def response = HttpResponse.serverError('replacement body')
        Consumer<Throwable> completion

        when:
        span.end(request, HttpResponse.ok(Flux.never()))
        span.end(replacement, response)

        then:
        1 * request.whenResponseCompleted(_) >> { Consumer callback -> completion = callback; true }
        0 * instrumenter.end(_, _, _, _)

        when:
        completion.accept(null)

        then:
        1 * instrumenter.end(Context.root(), replacement, response, null)
    }

    void 'ends the server span when the request is cancelled before a response'() {
        given:
        HttpRequest<Object> request = HttpRequest.GET('/test')
        Context spanContext = Context.root().with(SPAN, 'first')

        when:
        Mono.from(filter.startSpan(request, emptyContext(), new TestContinuation(Mono.never()))).subscribe().dispose()

        then:
        1 * instrumenter.shouldStart(Context.root(), request) >> true
        1 * instrumenter.start(Context.root(), request) >> spanContext
        1 * instrumenter.end(spanContext, request, null, null)

        when: 'the response filters run anyway'
        filter.endSpan(request, HttpResponse.ok(), MutablePropagatedContext.of(PropagatedContext.empty()))

        then: 'the span is not ended twice'
        0 * instrumenter.end(_, _, _, _)
    }

    void 'does not end the server span on cancel after the response was emitted'() {
        given:
        HttpRequest<Object> request = HttpRequest.GET('/test')
        MutableHttpResponse<Object> response = HttpResponse.ok()
        Context spanContext = Context.root().with(SPAN, 'first')

        when: 'downstream cancels after receiving the response, before the response filters ran'
        Flux.from(filter.startSpan(request, emptyContext(), new TestContinuation(Flux.just(response, response))))
            .take(1).blockLast(Duration.ofSeconds(3))

        then:
        1 * instrumenter.shouldStart(_, request) >> true
        1 * instrumenter.start(_, request) >> spanContext
        0 * instrumenter.end(_, _, _, _)

        when:
        filter.endSpan(request, response, MutablePropagatedContext.of(PropagatedContext.empty()))

        then:
        1 * instrumenter.end(spanContext, request, response, null)
    }

    void 'the span is propagated to the downstream and ended once by the response filter'() {
        given:
        HttpRequest<Object> request = HttpRequest.GET('/test')
        MutableHttpResponse<Object> response = HttpResponse.ok()
        Context spanContext = Context.root().with(SPAN, 'first')
        def propagatedContext = emptyContext()
        def continuation = new TestContinuation(Mono.just(response))

        when:
        Mono.from(filter.startSpan(request, propagatedContext, continuation)).block()

        then:
        1 * instrumenter.shouldStart(_, request) >> true
        1 * instrumenter.start(_, request) >> spanContext
        0 * instrumenter.end(_, _, _, _)
        continuation.proceededContext.findOrNull(OpenTelemetryPropagationContext).context().get(SPAN) == 'first'

        and: 'the context of the filter is left to the downstream'
        propagatedContext.context.findOrNull(OpenTelemetryPropagationContext) == null

        when:
        filter.endSpan(request, response, MutablePropagatedContext.of(PropagatedContext.empty()))
        filter.endSpan(request, response, MutablePropagatedContext.of(PropagatedContext.empty()))

        then:
        1 * instrumenter.end(spanContext, request, response, null)
    }

    void 'the response filter ends the span with the replacement when a downstream filter replaced the request'() {
        given:
        HttpRequest<Object> request = HttpRequest.GET('/test')
        HttpRequest<Object> replacement = HttpRequest.GET('/test')
        MutableHttpResponse<Object> response = HttpResponse.ok()
        Context spanContext = Context.root().with(SPAN, 'first')
        def continuation = new TestContinuation(Mono.just(response))

        when:
        Mono.from(filter.startSpan(request, emptyContext(), continuation)).block()

        then:
        1 * instrumenter.shouldStart(_, request) >> true
        1 * instrumenter.start(_, request) >> spanContext
        request.getAttribute(OpenTelemetryServerFilter.SPAN).present

        when: 'the response filter sees the replacement, which has no span attribute'
        filter.endSpan(replacement, response, MutablePropagatedContext.of(continuation.proceededContext))

        then: 'the instrumenter ends the span with the replacement, and the span attribute of the original is removed'
        1 * instrumenter.end(spanContext, replacement, response, null)
        !request.getAttribute(OpenTelemetryServerFilter.SPAN).present
    }

    void 'the parent is the propagated context, not the current thread context'() {
        given:
        HttpRequest<Object> request = HttpRequest.GET('/test')
        Context parent = Context.root().with(SPAN, 'parent')
        def propagatedContext = MutablePropagatedContext.of(PropagatedContext.empty().plus(new OpenTelemetryPropagationContext(parent)))

        when:
        def scope = Context.root().with(SPAN, 'leaked').makeCurrent()
        try {
            filter.startSpan(request, propagatedContext, new TestContinuation(Mono.never()))
        } finally {
            scope.close()
        }

        then:
        1 * instrumenter.shouldStart(parent, request) >> false
        0 * instrumenter.start(_, _)
    }

    void 'an exception of the route or an error status marks the span as an error'() {
        given:
        HttpRequest<Object> request = HttpRequest.GET('/test')
        Context spanContext = Context.root().with(SPAN, 'first')
        def exception = new IllegalStateException('boom')
        MutableHttpResponse<Object> response = HttpResponse.status(HttpStatus.INTERNAL_SERVER_ERROR)
        RouteAttributes.setException(response, exception)

        when:
        filter.startSpan(request, emptyContext(), new TestContinuation(Mono.never()))
        filter.endSpan(request, response, MutablePropagatedContext.of(PropagatedContext.empty()))

        then:
        1 * instrumenter.shouldStart(_, request) >> true
        1 * instrumenter.start(_, request) >> spanContext
        1 * instrumenter.end(spanContext, request, response, exception)
    }

    void 'a span started when the filter runs again for the same request is finished'() {
        given:
        HttpRequest<Object> request = HttpRequest.GET('/test')
        MutableHttpResponse<Object> response = HttpResponse.ok()
        Context first = Context.root().with(SPAN, 'first')
        Context second = Context.root().with(SPAN, 'second')
        def error = new IllegalStateException('boom')

        when: 'the first pass fails'
        Mono.from(filter.startSpan(request, emptyContext(), new TestContinuation(Mono.error(error))))
            .onErrorResume { Mono.empty() }.block()

        then:
        1 * instrumenter.shouldStart(_, request) >> true
        1 * instrumenter.start(_, request) >> first
        1 * instrumenter.end(first, request, null, error)

        when: 'the filter runs again for the same request'
        Mono.from(filter.startSpan(request, emptyContext(), new TestContinuation(Mono.just(response)))).block()
        filter.endSpan(request, response, MutablePropagatedContext.of(PropagatedContext.empty()))

        then: 'a new span is started and ended'
        1 * instrumenter.shouldStart(_, request) >> true
        1 * instrumenter.start(_, request) >> second
        1 * instrumenter.end(second, request, response, null)
    }

    void 'no second span is started while the span of the request is in flight'() {
        given:
        HttpRequest<Object> request = HttpRequest.GET('/test')
        Context first = Context.root().with(SPAN, 'first')
        Publisher<HttpResponse<?>> second = Mono.never()

        def secondContinuation = new TestContinuation(second)

        when:
        filter.startSpan(request, emptyContext(), new TestContinuation(Mono.never()))
        def secondResult = filter.startSpan(request, emptyContext(), secondContinuation)

        then:
        1 * instrumenter.shouldStart(_, request) >> true
        1 * instrumenter.start(_, request) >> first
        0 * instrumenter.start(_, _)
        secondResult.is(second)

        and: 'the second pass, e.g. the error handler, is traced by the span in flight'
        secondContinuation.proceededContext.findOrNull(OpenTelemetryPropagationContext).context().get(SPAN) == 'first'
    }

    private static MutablePropagatedContext emptyContext() {
        MutablePropagatedContext.of(PropagatedContext.empty())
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
            Sinks.One<HttpResponse<?>> sink = Sinks.one()
            Disposable subscription = Mono.from(realFilter.startSpan(HttpRequest.GET('/test'), emptyContext(), new TestContinuation(sink.asMono())))
                .subscribe({}, {})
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

    static class TestContinuation implements FilterContinuation<Publisher<HttpResponse<?>>> {

        final Publisher<HttpResponse<?>> downstream
        PropagatedContext proceededContext

        TestContinuation(Publisher<HttpResponse<?>> downstream) {
            this.downstream = downstream
        }

        @Override
        FilterContinuation<Publisher<HttpResponse<?>>> request(HttpRequest<?> request) {
            return this
        }

        @Override
        Publisher<HttpResponse<?>> proceed() {
            proceededContext = PropagatedContext.getOrEmpty()
            return downstream
        }
    }
}
