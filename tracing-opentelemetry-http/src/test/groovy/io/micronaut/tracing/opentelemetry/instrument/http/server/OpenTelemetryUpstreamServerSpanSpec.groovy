package io.micronaut.tracing.opentelemetry.instrument.http.server

import io.micronaut.context.ApplicationContext
import io.micronaut.core.propagation.MutablePropagatedContext
import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpResponse
import io.micronaut.http.MutableHttpResponse
import io.micronaut.http.filter.ServerFilterChain
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.context.Context
import io.opentelemetry.context.Scope
import io.opentelemetry.instrumentation.api.instrumenter.Instrumenter
import io.opentelemetry.instrumentation.api.instrumenter.SpanKindExtractor
import io.opentelemetry.instrumentation.api.instrumenter.SpanNameExtractor
import io.opentelemetry.instrumentation.api.semconv.http.HttpServerAttributesExtractor
import io.opentelemetry.instrumentation.api.semconv.http.HttpServerAttributesGetter
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import org.reactivestreams.Publisher
import reactor.core.publisher.Mono
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

/**
 * A servlet container instrumented with OpenTelemetry starts the server span of the request and makes it current
 * on the request thread before Micronaut handles the request, without a Micronaut propagated context.
 */
class OpenTelemetryUpstreamServerSpanSpec extends Specification {

    @AutoCleanup
    ApplicationContext context = ApplicationContext.run(
        'otel.register.global': false,
        'micronaut.application.name': 'test-app'
    )

    PollingConditions conditions = new PollingConditions()

    void 'a server span started by an upstream instrumentation is not duplicated'() {
        given:
        InMemorySpanExporter exporter = context.getBean(InMemorySpanExporter)
        OpenTelemetryServerFilter filter = context.getBean(OpenTelemetryServerFilter)
        Instrumenter<String, Void> upstream = Instrumenter.<String, Void> builder(context.getBean(OpenTelemetry), 'upstream', { it } as SpanNameExtractor<String>)
            .addAttributesExtractor(HttpServerAttributesExtractor.create(new UpstreamGetter()))
            .buildInstrumenter(SpanKindExtractor.alwaysServer())
        ServerFilterChain chain = new ServerFilterChain() {
            @Override
            Publisher<MutableHttpResponse<?>> proceed(HttpRequest<?> request) {
                Mono.just(HttpResponse.ok()).doOnNext { response ->
                    // as the response filter of the tracing phase, which ends the server span
                    context.getBean(OpenTelemetryServerResponseFilter).finishResponse(request, response, MutablePropagatedContext.of(PropagatedContext.getOrEmpty()))
                }
            }
        }

        when:
        Context upstreamContext = upstream.start(Context.root(), 'upstream server span')
        Scope scope = upstreamContext.makeCurrent()
        try {
            Mono.from(filter.doFilter(HttpRequest.GET('/upstream'), chain)).block()
        } finally {
            scope.close()
        }
        upstream.end(upstreamContext, 'upstream server span', null, null)

        then:
        conditions.eventually {
            def serverSpans = exporter.finishedSpanItems.findAll { it.kind == SpanKind.SERVER }
            assert serverSpans*.name == ['upstream server span']
        }
    }

    /**
     * The upstream instrumentation is an HTTP server instrumentation, like the one of a servlet container.
     */
    static class UpstreamGetter implements HttpServerAttributesGetter<String, Void> {
        String getHttpRequestMethod(String request) { "GET" }
        List<String> getHttpRequestHeader(String request, String name) { [] }
        Integer getHttpResponseStatusCode(String request, Void response, Throwable error) { 200 }
        List<String> getHttpResponseHeader(String request, Void response, String name) { [] }
        String getUrlScheme(String request) { "http" }
        String getUrlPath(String request) { "/upstream" }
        String getUrlQuery(String request) { null }
    }
}
