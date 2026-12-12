package io.micronaut.tracing.opentelemetry.instrument.http.server

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Replaces
import io.micronaut.context.annotation.Requires
import io.micronaut.core.io.socket.SocketUtils
import io.micronaut.http.HttpRequest
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.management.endpoint.annotation.Endpoint
import io.micronaut.management.endpoint.annotation.Read
import io.micronaut.runtime.server.EmbeddedServer
import io.micronaut.tracing.opentelemetry.instrument.util.OpenTelemetryExclusionsConfiguration
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.data.SpanData
import jakarta.inject.Singleton
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.util.function.Predicate

class ManagementEndpointExclusionsSpec extends Specification {

    private static final String SPEC_NAME = "ManagementEndpointExclusionsSpec"

    ApplicationContext context
    EmbeddedServer server
    HttpClient client

    void cleanup() {
        client?.close()
        server?.stop()
        context?.close()
    }

    void "the management endpoints are not traced by default"() {
        given:
        start()

        expect:
        tracedPaths('/health', '/health/liveness', '/custom', '/healthy') == ['/healthy'] as Set
    }

    void "an application route under the path of an endpoint is traced"() {
        given:
        start()

        expect:
        tracedPaths('/custom', '/custom/orders') == ['/custom/orders'] as Set
    }

    void "the management endpoints are traced when the exclusion is disabled"() {
        given:
        start('tracing.opentelemetry.http.server.exclude-management-endpoints': false)

        expect:
        tracedPaths('/health', '/custom', '/healthy') == ['/health', '/custom', '/healthy'] as Set
    }

    void "a management endpoint can be traced again"() {
        given:
        start('tracing.opentelemetry.http.server.traced-management-endpoints': ['health'])

        expect:
        tracedPaths('/health', '/custom', '/healthy') == ['/health', '/healthy'] as Set
    }

    void "the management endpoints are excluded under their base path, with the configured exclusions"() {
        given:
        start('endpoints.all.path': '/manage', 'endpoints.custom.path': '/other', 'otel.exclusions[0]': '/healthy')

        expect:
        tracedPaths('/manage/health', '/manage/other', '/healthy', '/hello') == ['/hello'] as Set
    }

    void "the management endpoints are excluded under the endpoints context path, not an application route at their path"() {
        given:
        start('endpoints.all.context-path': '/admin', 'spec.health-controller': true)

        expect:
        tracedPaths('/admin/health', '/admin/custom', '/health') == ['/health'] as Set
    }

    void "the management endpoints are excluded on the management port, not an application route at their path"() {
        given:
        int managementPort = SocketUtils.findAvailableTcpPort()
        start('endpoints.all.port': managementPort, 'spec.health-controller': true)
        String managementTraceId = '0af7651916cd43dd8448eb211c80319c'
        String applicationTraceId = '4bf92f3577b34da6a3ce929d0e0e4736'

        when: 'the endpoint and the application route at its path are called, each in its own sampled trace'
        get(new URL("http://localhost:$managementPort/health"), managementTraceId)
        get(new URL(server.URL, '/health'), applicationTraceId)

        then:
        tracedPaths() == ['/health'] as Set
        serverSpans().size() == 2
        serverSpans().findAll { path(it) == '/health' }*.traceId == [applicationTraceId]
    }

    void "a replacement exclusions configuration keeps its exclusion test"() {
        given:
        start('spec.custom-exclusions': true)

        expect:
        tracedPaths('/hello', '/healthy', '/health') == ['/healthy'] as Set
    }

    private void start(Map<String, Object> properties = [:]) {
        context = ApplicationContext.run([
            'spec.name'                       : SPEC_NAME,
            'micronaut.server.port'           : -1,
            'endpoints.health.sensitive'      : false,
            'endpoints.health.details-visible': 'ANONYMOUS'
        ] + properties)
        server = context.getBean(EmbeddedServer).start()
        client = context.createBean(HttpClient, server.URL)
    }

    /**
     * Calls the paths, then {@code /done}, and returns the paths of the server spans recorded once the span of
     * {@code /done} is recorded.
     */
    private Set<String> tracedPaths(String... paths) {
        for (String path : paths + ['/done']) {
            try {
                client.toBlocking().exchange(HttpRequest.GET(path), String)
            } catch (HttpClientResponseException ignored) {
                // e.g. a health check reporting DOWN
            }
        }
        new PollingConditions(timeout: 10).eventually {
            assert serverSpanPaths().contains('/done')
        }
        serverSpanPaths() - '/done'
    }

    private List serverSpans() {
        context.getBean(InMemorySpanExporter).finishedSpanItems.findAll { it.kind == SpanKind.SERVER }
    }

    private Set<String> serverSpanPaths() {
        serverSpans().collect { path(it) }.toSet()
    }

    private static String path(SpanData span) {
        span.attributes.asMap().find { k, v -> k.key == 'url.path' }?.value as String
    }

    /**
     * Calls the URL without the traced HTTP client, whose propagation would replace the trace context, so that the
     * request is in the given sampled trace.
     */
    private static void get(URL url, String traceId) {
        HttpURLConnection connection = (HttpURLConnection) url.openConnection()
        try {
            connection.setRequestProperty('traceparent', "00-$traceId-00f067aa0ba902b7-01")
            assert connection.responseCode == 200
            connection.inputStream.text
        } finally {
            connection.disconnect()
        }
    }

    @Controller
    @Requires(property = "spec.name", value = SPEC_NAME)
    static class TestController {

        @Get("/healthy")
        String healthy() {
            "healthy"
        }

        @Get("/hello")
        String hello() {
            "hello"
        }

        @Get("/done")
        String done() {
            "done"
        }

        @Get("/custom/orders")
        String orders() {
            "orders"
        }
    }

    @Controller
    @Requires(property = "spec.name", value = SPEC_NAME)
    @Requires(property = "spec.health-controller")
    static class HealthController {

        @Get("/health")
        String health() {
            "application health"
        }
    }

    @Singleton
    @Replaces(OpenTelemetryExclusionsConfiguration)
    @Requires(property = "spec.name", value = SPEC_NAME)
    @Requires(property = "spec.custom-exclusions")
    static class CustomExclusionsConfiguration extends OpenTelemetryExclusionsConfiguration {

        @Override
        Predicate<String> exclusionTest() {
            { String path -> path == '/hello' } as Predicate<String>
        }
    }

    @Endpoint(id = "custom", defaultSensitive = false)
    @Requires(property = "spec.name", value = SPEC_NAME)
    static class CustomEndpoint {

        @Read
        String read() {
            "custom"
        }
    }
}
