package io.micronaut.tracing.opentelemetry.instrument.http

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Replaces
import io.micronaut.context.annotation.Requires
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpResponse
import io.micronaut.http.MutableHttpRequest
import io.micronaut.http.annotation.Controller
import io.micronaut.http.filter.FilterContinuation
import io.micronaut.tracing.opentelemetry.instrument.http.client.OpenTelemetryClientFilter
import io.micronaut.http.annotation.Get
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.inject.qualifiers.Qualifiers
import io.micronaut.runtime.server.EmbeddedServer
import io.micronaut.tracing.opentelemetry.instrument.http.client.MicronautHttpClientTelemetryFactory
import io.micronaut.tracing.opentelemetry.instrument.http.server.MicronautHttpServerTelemetryFactory
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.api.common.AttributesBuilder
import io.opentelemetry.api.trace.SpanContext
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.api.trace.TraceFlags
import io.opentelemetry.api.trace.TraceState
import io.opentelemetry.context.Context
import io.opentelemetry.context.ContextKey
import io.opentelemetry.instrumentation.api.instrumenter.AttributesExtractor
import io.opentelemetry.instrumentation.api.instrumenter.ContextCustomizer
import io.opentelemetry.instrumentation.api.instrumenter.ErrorCauseExtractor
import io.opentelemetry.instrumentation.api.instrumenter.Instrumenter
import io.opentelemetry.instrumentation.api.instrumenter.OperationListener
import io.opentelemetry.instrumentation.api.instrumenter.SpanLinksBuilder
import io.opentelemetry.instrumentation.api.instrumenter.SpanLinksExtractor
import io.opentelemetry.instrumentation.api.instrumenter.SpanNameExtractor
import io.opentelemetry.instrumentation.api.instrumenter.SpanStatusBuilder
import io.opentelemetry.instrumentation.api.instrumenter.SpanStatusExtractor
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.semconv.ExceptionAttributes
import io.opentelemetry.semconv.HttpAttributes
import jakarta.inject.Singleton
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class MicronautHttpTelemetryFactorySpec extends Specification {

    private static final String SPEC_NAME = "MicronautHttpTelemetryFactorySpec"
    private static final AttributeKey<String> CLIENT_WILDCARD_ATTRIBUTE = AttributeKey.stringKey("test.client.wildcard")
    private static final AttributeKey<String> SERVER_WILDCARD_ATTRIBUTE = AttributeKey.stringKey("test.server.wildcard")
    private static final ContextKey<Boolean> CLIENT_CONTEXT_KEY = ContextKey.named("test-client-context-customizer")
    private static final ContextKey<Boolean> SERVER_CONTEXT_KEY = ContextKey.named("test-server-context-customizer")
    private static final SpanContext CLIENT_LINKED_CONTEXT = SpanContext.create(
        "00000000000000000000000000000001",
        "0000000000000001",
        TraceFlags.getSampled(),
        TraceState.getDefault()
    )
    private static final SpanContext SERVER_LINKED_CONTEXT = SpanContext.create(
        "00000000000000000000000000000002",
        "0000000000000002",
        TraceFlags.getSampled(),
        TraceState.getDefault()
    )

    ApplicationContext context

    void cleanup() {
        context?.close()
        CustomHttpTelemetryFactory.reset()
    }

    void "starts ApplicationContext with default http telemetry instrumenters"() {
        when:
        context = startContext(false)

        then:
        context.getBean(Instrumenter, Qualifiers.byName("micronautHttpClientTelemetryInstrumenter"))
        context.getBean(Instrumenter, Qualifiers.byName("micronautHttpServerTelemetryInstrumenter"))
    }

    void "records default http request duration metrics"() {
        given:
        context = startContext(false)
        def server = context.getBean(EmbeddedServer).start()
        def client = context.getBean(TestClient)

        when:
        client.route("abc")

        then:
        new PollingConditions().eventually {
            def metricNames = context.getBean(InMemoryMetricReader).collectAllMetrics()*.name
            metricNames.contains("http.client.request.duration")
            metricNames.contains("http.server.request.duration")
        }

        cleanup:
        server?.stop()
    }

    void "uses replacement client and server span name extractors"() {
        given:
        context = startContext(true)
        def server = context.getBean(EmbeddedServer).start()
        def client = context.getBean(TestClient)

        when:
        client.name()

        then:
        new PollingConditions().eventually {
            def spans = context.getBean(InMemorySpanExporter).finishedSpanItems
            spans.find { it.kind == SpanKind.CLIENT }.name == "custom-client-span"
            spans.find { it.kind == SpanKind.SERVER }.name == "custom-server-span"
        }

        cleanup:
        server?.stop()
    }

    void "applies client and server list contributors and preserves route attribute"() {
        given:
        context = startContext(true)
        def server = context.getBean(EmbeddedServer).start()
        def client = context.getBean(TestClient)

        when:
        client.route("abc")

        then:
        new PollingConditions().eventually {
            def spans = context.getBean(InMemorySpanExporter).finishedSpanItems
            def clientSpan = spans.find { it.kind == SpanKind.CLIENT }
            def serverSpan = spans.find { it.kind == SpanKind.SERVER }
            clientSpan
            serverSpan
            clientSpan.links*.spanContext == [CLIENT_LINKED_CONTEXT]
            serverSpan.links*.spanContext == [SERVER_LINKED_CONTEXT]
            clientSpan.attributes.get(CLIENT_WILDCARD_ATTRIBUTE) == "client"
            serverSpan.attributes.get(SERVER_WILDCARD_ATTRIBUTE) == "server"
            serverSpan.attributes.get(HttpAttributes.HTTP_ROUTE) == "/route/{id}"
            CustomHttpTelemetryFactory.clientContextCustomizerInvocations.get() == 1
            CustomHttpTelemetryFactory.clientContextVisible.get() == 1
            CustomHttpTelemetryFactory.serverContextCustomizerInvocations.get() == 1
            CustomHttpTelemetryFactory.serverContextVisible.get() == 1
            CustomHttpTelemetryFactory.clientListenerStart.get() == 1
            CustomHttpTelemetryFactory.clientListenerEnd.get() == 1
            CustomHttpTelemetryFactory.serverListenerStart.get() == 1
            CustomHttpTelemetryFactory.serverListenerEnd.get() == 1
        }

        cleanup:
        server?.stop()
    }

    void "uses replacement client and server error cause extractors on failures"() {
        given:
        context = startContext(true)
        def server = context.getBean(EmbeddedServer).start()
        def client = context.getBean(TestClient)

        when:
        client.wrappedFailure()

        then:
        thrown(HttpClientResponseException)
        new PollingConditions().eventually {
            def spans = context.getBean(InMemorySpanExporter).finishedSpanItems
            def clientSpan = spans.find { it.kind == SpanKind.CLIENT }
            def serverSpan = spans.find { it.kind == SpanKind.SERVER }
            clientSpan
            serverSpan
            clientSpan.events*.attributes*.get(ExceptionAttributes.EXCEPTION_TYPE) == [ClientMappedException.canonicalName]
            serverSpan.events*.attributes*.get(ExceptionAttributes.EXCEPTION_TYPE) == [ServerMappedException.canonicalName]
            CustomHttpTelemetryFactory.clientErrorCauseExtractorInvocations.get() == 1
            CustomHttpTelemetryFactory.serverErrorCauseExtractorInvocations.get() == 1
        }

        cleanup:
        server?.stop()
    }

    void "uses replacement client and server span status extractors that leave failures unset"() {
        given:
        context = startContext(true)
        def server = context.getBean(EmbeddedServer).start()
        def client = context.getBean(TestClient)

        when:
        client.failure()

        then:
        thrown(HttpClientResponseException)
        new PollingConditions().eventually {
            def spans = context.getBean(InMemorySpanExporter).finishedSpanItems
            def clientSpan = spans.find { it.kind == SpanKind.CLIENT }
            def serverSpan = spans.find { it.kind == SpanKind.SERVER }
            clientSpan
            serverSpan
            clientSpan.status.statusCode == StatusCode.UNSET
            serverSpan.status.statusCode == StatusCode.UNSET
            serverSpan.attributes.get(HttpAttributes.HTTP_ROUTE) == "/failure"
            CustomHttpTelemetryFactory.clientStatusExtractor.get() == 1
            CustomHttpTelemetryFactory.serverStatusExtractor.get() == 1
        }

        cleanup:
        server?.stop()
    }

    void "ends the client span once when the rest of the filter chain #description"() {
        given:
        context = startContext(true)
        def filter = context.getBean(OpenTelemetryClientFilter)
        FilterContinuation<CompletionStage<HttpResponse<?>>> continuation = Mock()
        continuation.proceed() >> { args -> chainResult.call() }

        when:
        def response = null
        Throwable error = null
        try {
            response = filter.doFilter(HttpRequest.GET("/chain"), continuation).toCompletableFuture().get(10, TimeUnit.SECONDS)
        } catch (IllegalStateException e) {
            error = e
        }

        then:
        response == null
        (error != null) == failed
        context.getBean(InMemorySpanExporter).finishedSpanItems*.kind == [SpanKind.CLIENT]
        CustomHttpTelemetryFactory.clientListenerStart.get() == 1
        CustomHttpTelemetryFactory.clientListenerEnd.get() == 1

        where:
        description                     | chainResult                                         | failed
        'completes without a response'  | { -> CompletableFuture.completedFuture(null) }      | false
        'throws'                        | { -> throw new IllegalStateException('chain') }     | true
    }

    void "records the response of a client response exception the rest of the filter chain #description"() {
        given:
        context = startContext(true)
        def filter = context.getBean(OpenTelemetryClientFilter)
        def exception = new HttpClientResponseException("not found", HttpResponse.notFound())
        FilterContinuation<CompletionStage<HttpResponse<?>>> continuation = Mock()
        continuation.proceed() >> { args -> chainResult.call(exception) }

        when:
        Throwable error = null
        try {
            filter.doFilter(HttpRequest.GET("/chain"), continuation).toCompletableFuture().get(10, TimeUnit.SECONDS)
        } catch (HttpClientResponseException e) {
            error = e
        } catch (ExecutionException e) {
            error = e.cause
        }

        then:
        error.is(exception)
        def spans = context.getBean(InMemorySpanExporter).finishedSpanItems
        spans*.kind == [SpanKind.CLIENT]
        spans[0].attributes.get(HttpAttributes.HTTP_RESPONSE_STATUS_CODE) == 404L

        where:
        description | chainResult
        'throws'    | { HttpClientResponseException ex -> throw ex }
        'completes' | { HttpClientResponseException ex -> CompletableFuture.failedFuture(ex) }
    }

    private static ApplicationContext startContext(boolean custom) {
        ApplicationContext.run([
            "spec.name"                     : SPEC_NAME,
            "otel.register.global"          : false,
            "micronaut.application.name"    : "test-app",
            "custom.http.telemetry.enabled" : custom
        ], Environment.TEST)
    }

    @Client("/")
    @Requires(property = "spec.name", value = SPEC_NAME)
    static interface TestClient {

        @Get("/name")
        String name()

        @Get("/route/{id}")
        String route(String id)

        @Get("/failure")
        String failure()

        @Get("/wrapped-failure")
        String wrappedFailure()
    }

    @Controller
    @Requires(property = "spec.name", value = SPEC_NAME)
    static class TestController {

        @Get("/name")
        String name() {
            "ok"
        }

        @Get("/route/{id}")
        String route(String id) {
            id
        }

        @Get("/failure")
        String failure() {
            throw new IllegalStateException("failure")
        }

        @Get("/wrapped-failure")
        String wrappedFailure() {
            throw new WrappedServerException()
        }
    }

    static class WrappedServerException extends RuntimeException {
    }

    static class ClientMappedException extends RuntimeException {
    }

    static class ServerMappedException extends RuntimeException {
    }

    @Requires(property = "spec.name", value = SPEC_NAME)
    @Requires(property = "custom.http.telemetry.enabled", value = "true")
    @Factory
    static class CustomHttpTelemetryFactory {

        static AtomicInteger clientListenerStart = new AtomicInteger()
        static AtomicInteger clientListenerEnd = new AtomicInteger()
        static AtomicInteger serverListenerStart = new AtomicInteger()
        static AtomicInteger serverListenerEnd = new AtomicInteger()
        static AtomicInteger clientStatusExtractor = new AtomicInteger()
        static AtomicInteger serverStatusExtractor = new AtomicInteger()
        static AtomicInteger clientErrorCauseExtractorInvocations = new AtomicInteger()
        static AtomicInteger serverErrorCauseExtractorInvocations = new AtomicInteger()
        static AtomicInteger clientContextCustomizerInvocations = new AtomicInteger()
        static AtomicInteger serverContextCustomizerInvocations = new AtomicInteger()
        static AtomicInteger clientContextVisible = new AtomicInteger()
        static AtomicInteger serverContextVisible = new AtomicInteger()

        static void reset() {
            clientListenerStart.set(0)
            clientListenerEnd.set(0)
            serverListenerStart.set(0)
            serverListenerEnd.set(0)
            clientStatusExtractor.set(0)
            serverStatusExtractor.set(0)
            clientErrorCauseExtractorInvocations.set(0)
            serverErrorCauseExtractorInvocations.set(0)
            clientContextCustomizerInvocations.set(0)
            serverContextCustomizerInvocations.set(0)
            clientContextVisible.set(0)
            serverContextVisible.set(0)
        }

        @MicronautHttpClientTelemetryFactory.Client
        @Singleton
        @Replaces(bean = SpanNameExtractor, factory = MicronautHttpClientTelemetryFactory, qualifier = MicronautHttpClientTelemetryFactory.Client)
        SpanNameExtractor<MutableHttpRequest<Object>> clientSpanNameExtractor() {
            { MutableHttpRequest<Object> ignored -> "custom-client-span" } as SpanNameExtractor<MutableHttpRequest<Object>>
        }

        @MicronautHttpServerTelemetryFactory.Server
        @Singleton
        @Replaces(bean = SpanNameExtractor, factory = MicronautHttpServerTelemetryFactory, qualifier = MicronautHttpServerTelemetryFactory.Server)
        SpanNameExtractor<HttpRequest<Object>> serverSpanNameExtractor() {
            { HttpRequest<Object> ignored -> "custom-server-span" } as SpanNameExtractor<HttpRequest<Object>>
        }

        @MicronautHttpClientTelemetryFactory.Client
        @Singleton
        @Replaces(bean = SpanStatusExtractor, factory = MicronautHttpClientTelemetryFactory, qualifier = MicronautHttpClientTelemetryFactory.Client)
        SpanStatusExtractor<MutableHttpRequest<Object>, HttpResponse<Object>> clientSpanStatusExtractor() {
            { SpanStatusBuilder spanStatusBuilder, MutableHttpRequest<Object> request, HttpResponse<Object> response, Throwable error ->
                // deliberately leaves the status unset
                clientStatusExtractor.incrementAndGet()
            } as SpanStatusExtractor<MutableHttpRequest<Object>, HttpResponse<Object>>
        }

        @MicronautHttpServerTelemetryFactory.Server
        @Singleton
        @Replaces(bean = SpanStatusExtractor, factory = MicronautHttpServerTelemetryFactory, qualifier = MicronautHttpServerTelemetryFactory.Server)
        SpanStatusExtractor<HttpRequest<Object>, HttpResponse<Object>> serverSpanStatusExtractor() {
            { SpanStatusBuilder spanStatusBuilder, HttpRequest<Object> request, HttpResponse<Object> response, Throwable error ->
                // deliberately leaves the status unset
                serverStatusExtractor.incrementAndGet()
            } as SpanStatusExtractor<HttpRequest<Object>, HttpResponse<Object>>
        }

        @MicronautHttpClientTelemetryFactory.Client
        @Singleton
        ErrorCauseExtractor clientErrorCauseExtractor() {
            { Throwable ignored ->
                clientErrorCauseExtractorInvocations.incrementAndGet()
                new ClientMappedException()
            } as ErrorCauseExtractor
        }

        @MicronautHttpServerTelemetryFactory.Server
        @Singleton
        ErrorCauseExtractor serverErrorCauseExtractor() {
            { Throwable ignored ->
                serverErrorCauseExtractorInvocations.incrementAndGet()
                new ServerMappedException()
            } as ErrorCauseExtractor
        }

        @MicronautHttpClientTelemetryFactory.Client
        @Singleton
        ContextCustomizer<MutableHttpRequest<Object>> clientContextCustomizer() {
            { Context context, MutableHttpRequest<Object> request, Attributes startAttributes ->
                clientContextCustomizerInvocations.incrementAndGet()
                context.with(CLIENT_CONTEXT_KEY, true)
            } as ContextCustomizer<MutableHttpRequest<Object>>
        }

        @MicronautHttpServerTelemetryFactory.Server
        @Singleton
        ContextCustomizer<HttpRequest<Object>> serverContextCustomizer() {
            { Context context, HttpRequest<Object> request, Attributes startAttributes ->
                serverContextCustomizerInvocations.incrementAndGet()
                context.with(SERVER_CONTEXT_KEY, true)
            } as ContextCustomizer<HttpRequest<Object>>
        }

        @MicronautHttpClientTelemetryFactory.Client
        @Singleton
        OperationListener clientOperationListener() {
            new OperationListener() {
                @Override
                Context onStart(Context context, Attributes startAttributes, long startNanos) {
                    clientListenerStart.incrementAndGet()
                    if (context.get(CLIENT_CONTEXT_KEY)) {
                        clientContextVisible.incrementAndGet()
                    }
                    context
                }

                @Override
                void onEnd(Context context, Attributes endAttributes, long endNanos) {
                    clientListenerEnd.incrementAndGet()
                }
            }
        }

        @MicronautHttpServerTelemetryFactory.Server
        @Singleton
        OperationListener serverOperationListener() {
            new OperationListener() {
                @Override
                Context onStart(Context context, Attributes startAttributes, long startNanos) {
                    serverListenerStart.incrementAndGet()
                    if (context.get(SERVER_CONTEXT_KEY)) {
                        serverContextVisible.incrementAndGet()
                    }
                    context
                }

                @Override
                void onEnd(Context context, Attributes endAttributes, long endNanos) {
                    serverListenerEnd.incrementAndGet()
                }
            }
        }

        @MicronautHttpClientTelemetryFactory.Client
        @Singleton
        SpanLinksExtractor<MutableHttpRequest<Object>> clientSpanLinksExtractor() {
            { SpanLinksBuilder spanLinks, Context parentContext, MutableHttpRequest<Object> request ->
                spanLinks.addLink(CLIENT_LINKED_CONTEXT)
            } as SpanLinksExtractor<MutableHttpRequest<Object>>
        }

        @MicronautHttpClientTelemetryFactory.Client
        @Singleton
        AttributesExtractor<MutableHttpRequest<?>, HttpResponse<?>> clientWildcardAttributesExtractor() {
            new AttributesExtractor<MutableHttpRequest<?>, HttpResponse<?>>() {
                @Override
                void onStart(AttributesBuilder attributes, Context parentContext, MutableHttpRequest<?> request) {
                    attributes.put(CLIENT_WILDCARD_ATTRIBUTE, "client")
                }

                @Override
                void onEnd(AttributesBuilder attributes, Context context, MutableHttpRequest<?> request, HttpResponse<?> response, Throwable error) {
                }
            }
        }

        @MicronautHttpServerTelemetryFactory.Server
        @Singleton
        SpanLinksExtractor<HttpRequest<Object>> serverSpanLinksExtractor() {
            { SpanLinksBuilder spanLinks, Context parentContext, HttpRequest<Object> request ->
                spanLinks.addLink(SERVER_LINKED_CONTEXT)
            } as SpanLinksExtractor<HttpRequest<Object>>
        }

        @MicronautHttpServerTelemetryFactory.Server
        @Singleton
        AttributesExtractor<HttpRequest<?>, HttpResponse<?>> serverWildcardAttributesExtractor() {
            new AttributesExtractor<HttpRequest<?>, HttpResponse<?>>() {
                @Override
                void onStart(AttributesBuilder attributes, Context parentContext, HttpRequest<?> request) {
                    attributes.put(SERVER_WILDCARD_ATTRIBUTE, "server")
                }

                @Override
                void onEnd(AttributesBuilder attributes, Context context, HttpRequest<?> request, HttpResponse<?> response, Throwable error) {
                }
            }
        }
    }
}
