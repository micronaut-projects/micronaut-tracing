package io.micronaut.tracing.opentracing.instrument.http

import io.jaegertracing.internal.JaegerSpan
import io.jaegertracing.internal.reporters.InMemoryReporter
import io.micronaut.context.ApplicationContext
import io.micronaut.core.convert.ConversionService
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpResponse
import io.micronaut.http.filter.ClientFilterChain
import io.micronaut.http.filter.ServerFilterChain
import io.opentracing.Scope
import io.opentracing.Span
import io.opentracing.Tracer
import reactor.core.publisher.Mono
import spock.lang.AutoCleanup
import spock.lang.Specification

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
}
