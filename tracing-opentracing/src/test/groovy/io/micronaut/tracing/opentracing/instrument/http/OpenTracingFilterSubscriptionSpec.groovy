package io.micronaut.tracing.opentracing.instrument.http

import io.jaegertracing.internal.JaegerSpan
import io.jaegertracing.internal.reporters.InMemoryReporter
import io.micronaut.context.ApplicationContext
import io.micronaut.core.convert.ConversionService
import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.core.propagation.PropagatedContextElement
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpResponse
import io.micronaut.http.MutableHttpRequest
import io.micronaut.http.cookie.Cookie
import io.micronaut.http.filter.ClientFilterChain
import io.micronaut.http.filter.ServerFilterChain
import io.opentracing.Scope
import io.opentracing.Span
import io.opentracing.Tracer
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class OpenTracingFilterSubscriptionSpec extends Specification {

    @AutoCleanup
    ApplicationContext context

    InMemoryReporter reporter

    Tracer tracer

    void setup() {
        reporter = new InMemoryReporter()
        context = ApplicationContext.builder([
                'tracing.jaeger.enabled'            : true,
                'tracing.jaeger.sampler.probability': 1
        ]).singletons(reporter).start()
        tracer = context.getBean(Tracer)
    }

    void 'client span records an exception thrown by the filter chain and is finished once'() {
        given:
        def filter = new OpenTracingClientFilter(tracer, ConversionService.SHARED, null)
        def publisher = filter.doFilter(HttpRequest.GET('/throwing-client'), { request ->
            throw new IllegalStateException('chain failed')
        } as ClientFilterChain)

        when:
        Mono.from(publisher).block()

        then:
        IllegalStateException e = thrown()
        e.message == 'chain failed'
        reporter.spans.size() == 1
        reporter.spans[0].operationName == 'GET /throwing-client'
        reporter.spans[0].tags['error'] == 'chain failed'
        tracer.activeSpan() == null
    }

    void 'server span records an exception thrown by the filter chain and is finished once'() {
        given:
        def filter = new OpenTracingServerFilter(tracer, ConversionService.SHARED, null)
        def publisher = filter.doFilter(HttpRequest.GET('/throwing-server'), { request ->
            throw new IllegalStateException('chain failed')
        } as ServerFilterChain)

        when:
        Mono.from(publisher).block()

        then:
        IllegalStateException e = thrown()
        e.message == 'chain failed'
        reporter.spans.size() == 1
        reporter.spans[0].operationName == 'GET /throwing-server'
        reporter.spans[0].tags['error'] == 'chain failed'
        tracer.activeSpan() == null
    }

    void 'each subscription of the client filter publisher is an attempt with its own span under the same parent'() {
        given:
        def filter = new OpenTracingClientFilter(tracer, ConversionService.SHARED, null)
        def request = HttpRequest.GET('/retried-client')
        List<String> sentTraceHeaders = []
        int attempts = 0
        def chain = { req ->
            sentTraceHeaders << req.headers.get('uber-trace-id')
            attempts++ == 0 ? Mono.error(new IllegalStateException('first attempt failed')) : Mono.just(HttpResponse.ok())
        } as ClientFilterChain
        Span parent = tracer.buildSpan('parent').start()

        when:
        def publisher
        try (Scope ignored = tracer.activateSpan(parent)) {
            publisher = filter.doFilter(request, chain)
        }
        def response = Mono.from(publisher).retry(1).block()
        parent.finish()

        then:
        response.status().code == 200
        List<JaegerSpan> clientSpans = reporter.spans.findAll { it.operationName == 'GET /retried-client' }
        clientSpans.size() == 2
        clientSpans*.context()*.spanId.toSet().size() == 2
        clientSpans.every { it.context().parentId == parent.context().spanId }
        clientSpans.every { it.context().traceId == parent.context().traceId }
        clientSpans[0].tags['error'] == 'first attempt failed'
        !clientSpans[1].tags.containsKey('error')
        sentTraceHeaders.size() == 2
        Long.parseUnsignedLong(sentTraceHeaders[0].split(":")[1], 16) == clientSpans[0].context().spanId
        Long.parseUnsignedLong(sentTraceHeaders[1].split(":")[1], 16) == clientSpans[1].context().spanId
    }

    void 'the client filter keeps the caller context when subscribed on another thread after the caller scope closed'() {
        given:
        def filter = new OpenTracingClientFilter(tracer, ConversionService.SHARED, null)
        PropagatedContext seen = null
        def chain = { req ->
            seen = PropagatedContext.getOrEmpty()
            Mono.just(HttpResponse.ok())
        } as ClientFilterChain

        when:
        def publisher
        try (PropagatedContext.Scope ignored = PropagatedContext.getOrEmpty().plus(new CallerElement()).propagate()) {
            publisher = filter.doFilter(HttpRequest.GET('/caller-context-client'), chain)
        }
        def response = Mono.from(publisher).subscribeOn(Schedulers.boundedElastic()).block()

        then:
        response.status().code == 200
        seen.find(CallerElement).isPresent()
        new PollingConditions(timeout: 10).eventually {
            assert reporter.spans.size() == 1
        }
    }

    void 'overlapping subscriptions of the client filter publisher each send the trace header of their own span'() {
        given:
        def filter = new OpenTracingClientFilter(tracer, ConversionService.SHARED, null)
        def request = HttpRequest.GET('/overlapping-client')
        def secondInjected = new CountDownLatch(1)
        Map<Integer, String> sentTraceHeaders = new ConcurrentHashMap<>()
        def attempts = new AtomicInteger()
        def chain = { req ->
            int attempt = attempts.getAndIncrement()
            if (attempt == 0) {
                // the first attempt is paused before it reads its headers, until the second one has injected its span
                return Mono.fromCallable {
                    assert secondInjected.await(10, TimeUnit.SECONDS)
                    sentTraceHeaders[0] = req.headers.get('uber-trace-id')
                    HttpResponse.ok()
                }.subscribeOn(Schedulers.boundedElastic())
            }
            sentTraceHeaders[attempt] = req.headers.get('uber-trace-id')
            secondInjected.countDown()
            Mono.just(HttpResponse.ok())
        } as ClientFilterChain

        when:
        def publisher = filter.doFilter(request, chain)
        def first = Mono.from(publisher).toFuture()
        def second = Mono.from(publisher).block()
        def firstResponse = first.get(10, TimeUnit.SECONDS)

        then:
        firstResponse.status().code == 200
        second.status().code == 200
        new PollingConditions(timeout: 10).eventually {
            assert reporter.spans.findAll { it.operationName == 'GET /overlapping-client' }.size() == 2
        }
        List<JaegerSpan> clientSpans = reporter.spans.findAll { it.operationName == 'GET /overlapping-client' }
        sentTraceHeaders.size() == 2
        sentTraceHeaders.values().collect { Long.parseUnsignedLong(it.split(':')[1], 16) }.toSet() ==
            clientSpans*.context()*.spanId.toSet()
    }

    void 'an overlapping attempt copies the request as received, and keeps its cookies when a filter adds one'() {
        given:
        def filter = new OpenTracingClientFilter(tracer, ConversionService.SHARED, null)
        def request = HttpRequest.GET('/overlapping-cookies').cookie(Cookie.of('a', '1')).header('X-Original', 'yes')
        def secondSent = new CountDownLatch(1)
        Map<Integer, Map<String, List<String>>> sentHeaders = new ConcurrentHashMap<>()
        def attempts = new AtomicInteger()
        def chain = { MutableHttpRequest<?> req ->
            int attempt = attempts.getAndIncrement()
            // a downstream filter of each attempt adds a cookie; the first attempt also changes a header
            req.cookie(Cookie.of('b', '2'))
            if (attempt == 0) {
                req.header('X-First', 'changed')
                return Mono.fromCallable {
                    assert secondSent.await(10, TimeUnit.SECONDS)
                    HttpResponse.ok()
                }.subscribeOn(Schedulers.boundedElastic())
            }
            sentHeaders[attempt] = req.headers.asMap()
            secondSent.countDown()
            Mono.just(HttpResponse.ok())
        } as ClientFilterChain

        when: 'the second attempt starts after the first one changed its request'
        def publisher = filter.doFilter(request, chain)
        def first = Mono.from(publisher).toFuture()
        def second = Mono.from(publisher).block()
        first.get(10, TimeUnit.SECONDS)

        then:
        second.status().code == 200
        Map<String, List<String>> secondHeaders = sentHeaders[1]
        secondHeaders.find { it.key.equalsIgnoreCase('X-First') } == null
        secondHeaders.find { it.key.equalsIgnoreCase('X-Original') }.value == ['yes']
        secondHeaders.find { it.key.equalsIgnoreCase('Cookie') }.value.join(';').split(';')*.trim().toSet() == ['a=1', 'b=2'] as Set
    }

    void 'an overlapping attempt keeps the cookie header values that cannot be added by name (#cookieHeader)'() {
        given:
        def filter = new OpenTracingClientFilter(tracer, ConversionService.SHARED, null)
        def request = HttpRequest.GET('/overlapping-same-name-cookies').header('Cookie', cookieHeader)
        def secondSent = new CountDownLatch(1)
        Map<Integer, Map<String, List<String>>> sentHeaders = new ConcurrentHashMap<>()
        def attempts = new AtomicInteger()
        def chain = { MutableHttpRequest<?> req ->
            int attempt = attempts.getAndIncrement()
            if (attempt == 0) {
                return Mono.fromCallable {
                    assert secondSent.await(10, TimeUnit.SECONDS)
                    HttpResponse.ok()
                }.subscribeOn(Schedulers.boundedElastic())
            }
            sentHeaders[attempt] = req.headers.asMap()
            secondSent.countDown()
            Mono.just(HttpResponse.ok())
        } as ClientFilterChain

        when:
        def publisher = filter.doFilter(request, chain)
        def first = Mono.from(publisher).toFuture()
        def second = Mono.from(publisher).block()
        first.get(10, TimeUnit.SECONDS)

        then:
        second.status().code == 200
        sentHeaders[1].find { it.key.equalsIgnoreCase('Cookie') }.value == [cookieHeader]

        where: 'cookies that share a name, in their order, and a cookie with an empty name'
        cookieHeader << ['a=1; a=2', 'a=1; =2']
    }

    static class CallerElement implements PropagatedContextElement {
    }
}
