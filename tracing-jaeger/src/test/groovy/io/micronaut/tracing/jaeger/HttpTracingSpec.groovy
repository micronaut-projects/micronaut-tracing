package io.micronaut.tracing.jaeger

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import io.jaegertracing.internal.JaegerSpan
import io.jaegertracing.internal.JaegerTracer
import io.jaegertracing.internal.metrics.InMemoryMetricsFactory
import io.jaegertracing.internal.reporters.InMemoryReporter
import io.micronaut.context.ApplicationContext
import io.micronaut.core.async.annotation.SingleResult
import io.micronaut.core.async.publisher.Publishers
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpResponse
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Error
import io.micronaut.http.annotation.Get
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.runtime.server.EmbeddedServer
import io.micronaut.scheduling.TaskExecutors
import io.micronaut.scheduling.annotation.ExecuteOn
import io.micronaut.tracing.annotation.ContinueSpan
import io.micronaut.tracing.annotation.NewSpan
import io.opentracing.Tracer
import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.slf4j.LoggerFactory
import org.reactivestreams.Publisher
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers
import spock.lang.AutoCleanup
import spock.lang.Issue
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

import static io.micronaut.http.HttpStatus.TOO_MANY_REQUESTS
import static io.micronaut.scheduling.TaskExecutors.BLOCKING
import static io.micronaut.scheduling.TaskExecutors.IO
import static java.time.temporal.ChronoUnit.MILLIS

/**
 * @author graemerocher
 * @since 1.0
 */
class HttpTracingSpec extends Specification {

    @AutoCleanup
    private ApplicationContext context

    private PollingConditions conditions = new PollingConditions()
    private EmbeddedServer embeddedServer
    private HttpClient client
    private InMemoryReporter reporter

    void setup() {
        context = ApplicationContext
                .builder('tracing.jaeger.enabled': true,
                         'tracing.jaeger.sampler.probability': 1)
                .singletons(
                        new InMemoryReporter(),
                        new InMemoryMetricsFactory())
                .start()

        embeddedServer = context.getBean(EmbeddedServer).start()
        client = context.createBean(HttpClient, embeddedServer.URL)
        reporter = context.getBean(InMemoryReporter)
    }

    void 'test basic HTTP tracing'() {
        expect:
        context.containsBean(Tracer)
        context.getBean(Tracer) instanceof JaegerTracer

        when:
        HttpResponse<String> response = client.toBlocking().exchange('/traced/hello/John', String)

        then:
        response
        conditions.eventually {
            reporter.spans.size() == 2

            JaegerSpan serverSpan = reporter.spans.find { it.operationName == 'GET /traced/hello/{name}' && it.tags['http.server'] == true }
            serverSpan != null
            serverSpan.tags['foo'] == 'bar'
            serverSpan.tags['http.path'] == '/traced/hello/John'
            serverSpan.tags['span.kind'] == 'server'

            JaegerSpan clientSpan = reporter.spans.find { it.operationName == 'GET /traced/hello/John' && it.tags['http.client'] == true }
            clientSpan != null
            clientSpan.tags['foo'] == null
            clientSpan.tags['http.path'] == '/traced/hello/John'
            clientSpan.tags['span.kind'] == 'client'

            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test basic HTTP tracing - blocking controller method'() {
        expect:
        context.containsBean(Tracer)
        context.getBean(Tracer) instanceof JaegerTracer

        when:
        HttpResponse<String> response = client.toBlocking().exchange('/traced/blocking/hello/John', String)

        then:
        response
        conditions.eventually {
            reporter.spans.size() == 2

            JaegerSpan span = reporter.spans.find { it.operationName == 'GET /traced/blocking/hello/{name}' }
            span != null
            span.tags['foo'] == 'bar'
            span.tags['http.path'] == '/traced/blocking/hello/John'

            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test basic response reactive HTTP tracing'() {
        expect:
        context.containsBean(Tracer)
        context.getBean(Tracer) instanceof JaegerTracer

        when:
        HttpResponse<String> response = client.toBlocking().exchange('/traced/response-reactive/John', String)

        then:
        response
        conditions.eventually {
            reporter.spans.size() == 2

            JaegerSpan span = reporter.spans.find { it.operationName == 'GET /traced/response-reactive/{name}' }
            span != null
            span.tags['foo'] == 'bar'
            span.tags['http.path'] == '/traced/response-reactive/John'

            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test reactive HTTP tracing'() {
        when:
        HttpResponse<String> response = client.toBlocking().exchange('/traced/reactive/John', String)

        then:
        response
        conditions.eventually {
            reporter.spans.size() == 2

            JaegerSpan span = reporter.spans.find { it.operationName == 'GET /traced/reactive/{name}' }
            span != null
            span.tags['foo'] == 'bar'
            span.tags['http.path'] == '/traced/reactive/John'

            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test basic HTTP trace error'() {
        when:
        client.toBlocking().exchange('/traced/error/John', String)

        then:
        HttpClientResponseException e = thrown()
        HttpResponse<?> response = e.response
        response

        conditions.eventually {
            reporter.spans.size() == 2

            JaegerSpan span = reporter.spans.find { it.tags.containsKey('http.client') }
            span.tags['http.path'] == '/traced/error/John'
            span.tags['http.status_code'] == 500
            span.tags['http.method'] == 'GET'
            span.tags['error'] == 'Internal Server Error'
            span.operationName == 'GET /traced/error/John'

            JaegerSpan serverSpan = reporter.spans.find { it.tags.containsKey('http.server') }
            serverSpan.tags['http.path'] == '/traced/error/John'
            serverSpan.tags['http.status_code'] == 500
            serverSpan.tags['http.method'] == 'GET'
            serverSpan.tags['error'] == 'Internal Server Error'
            serverSpan.operationName == 'GET /traced/error/{name}'

            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test basic HTTP trace error - blocking controller method'() {
        when:
        client.toBlocking().exchange('/traced/blocking/error/John', String)

        then:
        HttpClientResponseException e = thrown()
        HttpResponse<?> response = e.response
        response

        conditions.eventually {
            reporter.spans.size() == 2

            JaegerSpan span = reporter.spans.find { it.tags.containsKey('http.client') }
            span.tags['http.path'] == '/traced/blocking/error/John'
            span.tags['http.status_code'] == 500
            span.tags['http.method'] == 'GET'
            span.tags['error'] == 'Internal Server Error'
            span.operationName == 'GET /traced/blocking/error/John'

            JaegerSpan serverSpan = reporter.spans.find { it.tags.containsKey('http.server') }
            serverSpan.tags['http.path'] == '/traced/blocking/error/John'
            serverSpan.tags['http.status_code'] == 500
            serverSpan.tags['http.method'] == 'GET'
            serverSpan.tags['error'] == 'Internal Server Error'
            serverSpan.operationName == 'GET /traced/blocking/error/{name}'

            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test basic HTTP trace error - reactive'() {
        when:
        client.toBlocking().exchange('/traced/reactiveError/John', String)

        then:
        HttpClientResponseException e = thrown()
        HttpResponse<?> response = e.response
        response

        conditions.eventually {
            reporter.spans.size() == 2

            JaegerSpan span = reporter.spans.find { it.tags.containsKey('http.client') }
            span.tags['http.path'] == '/traced/reactiveError/John'
            span.tags['http.status_code'] == 500
            span.tags['http.method'] == 'GET'
            span.tags['error'] == 'Internal Server Error'
            span.operationName == 'GET /traced/reactiveError/John'

            JaegerSpan serverSpan = reporter.spans.find { it.tags.containsKey('http.server') }
            serverSpan.tags['http.path'] == '/traced/reactiveError/John'
            serverSpan.tags['http.status_code'] == 500
            serverSpan.tags['http.method'] == 'GET'
            serverSpan.tags['error'] == 'Internal Server Error'
            serverSpan.operationName == 'GET /traced/reactiveError/{name}'

            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test basic HTTP trace error - reactive with error handler'() {
        when:
        client.toBlocking().exchange('/traced/quota-error', String)

        then:
        HttpClientResponseException e = thrown()
        HttpResponse<?> response = e.response
        response

        conditions.eventually {
            reporter.spans.size() == 2

            JaegerSpan span = reporter.spans.find { it.tags.containsKey('http.client') }
            span.tags['http.path'] == '/traced/quota-error'
            span.tags['http.status_code'] == 429
            span.tags['http.method'] == 'GET'
            span.tags['error'] == 'retry later'
            span.operationName == 'GET /traced/quota-error'

            JaegerSpan serverSpan = reporter.spans.find { it.tags.containsKey('http.server') }
            serverSpan.tags['http.path'] == '/traced/quota-error'
            serverSpan.tags['http.status_code'] == 429
            serverSpan.tags['http.method'] == 'GET'
            serverSpan.tags['error'] == 'Too Many Requests'
            serverSpan.operationName == 'GET /traced/quota-error'

            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test delayed HTTP trace error'() {
        when:
        client.toBlocking().exchange('/traced/delayed-error/2s', String)

        then:
        HttpClientResponseException e = thrown()
        HttpResponse<?> response = e.response
        response

        conditions.eventually {
            reporter.spans.size() == 2

            JaegerSpan span = reporter.spans.find { it.tags.containsKey('http.client') }
            span.tags['http.path'] == '/traced/delayed-error/2s'
            span.tags['http.status_code'] == 500
            span.tags['http.method'] == 'GET'
            span.tags['error'] == 'Internal Server Error'
            span.operationName == 'GET /traced/delayed-error/2s'

            JaegerSpan serverSpan = reporter.spans.find { it.tags.containsKey('http.server') }
            serverSpan.tags['http.path'] == '/traced/delayed-error/2s'
            serverSpan.tags['http.status_code'] == 500
            serverSpan.tags['http.method'] == 'GET'
            serverSpan.tags['error'] == 'Internal Server Error'
            serverSpan.duration > TimeUnit.SECONDS.toMicros(2L)
            serverSpan.operationName == 'GET /traced/delayed-error/{duration}'

            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test continue HTTP tracing'() {
        when:
        HttpResponse<String> response = client.toBlocking().exchange('/traced/continued/John', String)

        then:
        response

        conditions.eventually {
            reporter.spans.size() == 4

            reporter.spans.find {
                it.operationName == 'GET /traced/hello/{name}' &&
                        it.tags['foo'] == 'bar' &&
                        it.tags['http.path'] == '/traced/hello/John' &&
                        it.tags['http.server']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/hello/{name}' &&
                        !it.tags['foo'] &&
                        it.tags['http.path'] == '/traced/hello/John' &&
                        it.tags['http.client']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/continued/{name}' &&
                        !it.tags['foo'] &&
                        it.tags['http.path'] == '/traced/continued/John' &&
                        it.tags['http.server']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/continued/John' &&
                        !it.tags['foo'] &&
                        it.tags['http.path'] == '/traced/continued/John' &&
                        it.tags['http.client']
            } != null

            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test continue HTTP tracing - blocking controller method'() {
        when:
        HttpResponse<String> response = client.toBlocking().exchange('/traced/blocking/continued/John', String)

        then:
        response

        conditions.eventually {
            reporter.spans.size() == 4

            reporter.spans.find {
                it.operationName == 'GET /traced/blocking/hello/{name}' &&
                        it.tags['foo'] == 'bar' &&
                        it.tags['http.path'] == '/traced/blocking/hello/John' &&
                        it.tags['http.server']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/blocking/hello/{name}' &&
                        !it.tags['foo'] &&
                        it.tags['http.path'] == '/traced/blocking/hello/John' &&
                        it.tags['http.client']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/blocking/continued/{name}' &&
                        !it.tags['foo'] &&
                        it.tags['http.path'] == '/traced/blocking/continued/John' &&
                        it.tags['http.server']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/blocking/continued/John' &&
                        !it.tags['foo'] &&
                        it.tags['http.path'] == '/traced/blocking/continued/John' &&
                        it.tags['http.client']
            } != null

            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test continue HTTP tracing - reactive'() {
        when:
        HttpResponse<String> response = client.toBlocking().exchange('/traced/continueRx/John', String)

        then:
        response

        conditions.eventually {
            reporter.spans.size() == 4

            reporter.spans.find {
                it.operationName == 'GET /traced/hello/{name}' &&
                        it.tags['foo'] == 'bar' &&
                        it.tags['http.path'] == '/traced/hello/John' &&
                        it.tags['http.server']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/hello/{name}' &&
                        !it.tags['foo'] &&
                        it.tags['http.path'] == '/traced/hello/John' &&
                        it.tags['http.client']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/continueRx/{name}' &&
                        !it.tags['foo'] &&
                        it.tags['http.path'] == '/traced/continueRx/John' &&
                        it.tags['http.server']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/continueRx/John' &&
                        !it.tags['foo'] &&
                        it.tags['http.path'] == '/traced/continueRx/John' &&
                        it.tags['http.client']
            } != null

            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test nested HTTP tracing'() {
        when:
        HttpResponse<String> response = client.toBlocking().exchange('/traced/nested/John', String)

        then:
        response

        conditions.eventually {
            reporter.spans.size() == 4

            reporter.spans.find {
                it.operationName == 'GET /traced/hello/{name}' &&
                        it.tags['foo'] == 'bar' &&
                        it.tags['http.path'] == '/traced/hello/John' &&
                        it.tags['http.server']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/hello/{name}' &&
                        !it.tags['foo'] &&
                        it.tags['http.path'] == '/traced/hello/John' &&
                        it.tags['http.client']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/nested/{name}' &&
                        !it.tags['foo'] &&
                        it.tags['http.path'] == '/traced/nested/John' &&
                        it.tags['http.server']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/nested/John' &&
                        !it.tags['foo'] &&
                        it.tags['http.path'] == '/traced/nested/John' &&
                        it.tags['http.client']
            } != null

            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    @Issue('https://github.com/micronaut-projects/micronaut-tracing/issues/236')
    void 'test nested HTTP tracing propagates trace context to the nested server span'() {
        when:
        HttpResponse<String> response = client.toBlocking().exchange('/traced/nested/John', String)

        then:
        response

        conditions.eventually {
            reporter.spans.size() == 4

            List<JaegerSpan> spans = reporter.spans
            spans.collect { it.context().traceId }.unique().size() == 1

            JaegerSpan nestedClientSpan = spans.find {
                it.operationName == 'GET /traced/nested/John' && it.tags['http.client']
            }
            nestedClientSpan != null

            JaegerSpan nestedServerSpan = spans.find {
                it.operationName == 'GET /traced/nested/{name}' && it.tags['http.server']
            }
            nestedServerSpan != null
            nestedServerSpan.context().parentId == nestedClientSpan.context().spanId

            JaegerSpan helloClientSpan = spans.find {
                it.operationName == 'GET /traced/hello/{name}' && it.tags['http.client']
            }
            helloClientSpan != null
            helloClientSpan.context().parentId == nestedServerSpan.context().spanId

            JaegerSpan helloServerSpan = spans.find {
                it.operationName == 'GET /traced/hello/{name}' && it.tags['http.server']
            }
            helloServerSpan != null
            helloServerSpan.context().parentId == helloClientSpan.context().spanId
        }
    }

    void 'client call nested in a reactive @NewSpan is a child of the internal span, path=#path'() {
        when:
        HttpResponse<String> response = client.toBlocking().exchange("/future/$path/John", String)

        then:
        response.body() == '(John)'

        and: 'the client span is a child of the @NewSpan span and the downstream server span a child of the client span'
        conditions.eventually {
            // the client and server spans of the test request, the @NewSpan span and the nested client and server spans
            reporter.spans.size() == 5

            List<JaegerSpan> spans = reporter.spans
            spans.collect { it.context().traceId }.unique().size() == 1

            JaegerSpan serverSpan = spans.find { it.operationName == "GET /future/$path/{input}".toString() && it.tags['http.server'] }
            JaegerSpan internalSpan = spans.find { it.operationName == 'transform' }
            JaegerSpan clientSpan = spans.find { it.operationName == 'GET /traced/hello/{name}' && it.tags['http.client'] }
            JaegerSpan downstreamServerSpan = spans.find { it.operationName == 'GET /traced/hello/{name}' && it.tags['http.server'] }
            serverSpan != null
            internalSpan != null
            clientSpan != null
            downstreamServerSpan != null
            internalSpan.context().parentId == serverSpan.context().spanId
            clientSpan.context().parentId == internalSpan.context().spanId
            downstreamServerSpan.context().parentId == clientSpan.context().spanId
        }

        where:
        path << ['toFuture', 'mono', 'clientFirstFuture', 'clientFirstMono']
    }

    void 'test nested HTTP tracing - blocking controller method'() {
        when:
        HttpResponse<String> response = client.toBlocking().exchange('/traced/blocking/nested/John', String)

        then:
        response

        conditions.eventually {
            reporter.spans.size() == 4

            reporter.spans.find {
                it.operationName == 'GET /traced/blocking/hello/{name}' &&
                        it.tags['foo'] == 'bar' &&
                        it.tags['http.path'] == '/traced/blocking/hello/John' &&
                        it.tags['http.server']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/blocking/hello/{name}' &&
                        !it.tags['foo'] &&
                        it.tags['http.path'] == '/traced/blocking/hello/John' &&
                        it.tags['http.client']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/blocking/nested/{name}' &&
                        !it.tags['foo'] &&
                        it.tags['http.path'] == '/traced/blocking/nested/John' &&
                        it.tags['http.server']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/blocking/nested/John' &&
                        !it.tags['foo'] &&
                        it.tags['http.path'] == '/traced/blocking/nested/John' &&
                        it.tags['http.client']
            } != null

            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test nested HTTP error tracing'() {
        when:
        client.toBlocking().exchange('/traced/nestedError/John', String)

        then:
        HttpClientResponseException e = thrown()
        e != null

        conditions.eventually {
            reporter.spans.size() == 4

            reporter.spans.find {
                it.operationName == 'GET /traced/error/{name}' &&
                        it.tags.containsKey('error') &&
                        it.tags['http.path'] == '/traced/error/John' &&
                        it.tags['http.status_code'] == 500 &&
                        it.tags['http.server']

            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/error/{name}' &&
                        it.tags['http.path'] == '/traced/error/John' &&
                        it.tags['http.status_code'] == 500 &&
                        it.tags['error'] == 'Internal Server Error' &&
                        it.tags['http.client']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/nestedError/{name}' &&
                        it.tags.containsKey('error') &&
                        it.tags['http.path'] == '/traced/nestedError/John' &&
                        it.tags['http.status_code'] == 500 &&
                        it.tags['http.server']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/nestedError/John' &&
                        it.tags['http.path'] == '/traced/nestedError/John' &&
                        it.tags['http.status_code'] == 500 &&
                        it.tags['error'] &&
                        it.tags['http.client']
            } != null

            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test nested HTTP error tracing - blocking controller method'() {
        when:
        client.toBlocking().exchange('/traced/blocking/nestedError/John', String)

        then:
        HttpClientResponseException e = thrown()
        e != null

        conditions.eventually {
            reporter.spans.size() == 4

            reporter.spans.find {
                it.operationName == 'GET /traced/blocking/error/{name}' &&
                        it.tags.containsKey('error') &&
                        it.tags['http.path'] == '/traced/blocking/error/John' &&
                        it.tags['http.status_code'] == 500 &&
                        it.tags['http.server']

            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/blocking/error/{name}' &&
                        it.tags['http.path'] == '/traced/blocking/error/John' &&
                        it.tags['http.status_code'] == 500 &&
                        it.tags['error'] == 'Internal Server Error' &&
                        it.tags['http.client']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/blocking/nestedError/{name}' &&
                        it.tags.containsKey('error') &&
                        it.tags['http.path'] == '/traced/blocking/nestedError/John' &&
                        it.tags['http.status_code'] == 500 &&
                        it.tags['http.server']
            } != null

            reporter.spans.find {
                it.operationName == 'GET /traced/blocking/nestedError/John' &&
                        it.tags['http.path'] == '/traced/blocking/nestedError/John' &&
                        it.tags['http.status_code'] == 500 &&
                        it.tags['error'] &&
                        it.tags['http.client']
            } != null

            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test continue nested HTTP tracing - reactive'() {
        when:
        HttpResponse<String> response = client.toBlocking().exchange('/traced/nestedReactive/John', String)

        then:
        response.body() == '10'

        and: 'all spans are finished'
        conditions.eventually {
            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test customising span name'() {
        when:
        client.toBlocking().exchange('/traced/customised/name', String)

        then:
        conditions.eventually {
            reporter.spans.any { it.operationName == 'custom name' }
            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test customising span name - blocking controller method'() {
        when:
        client.toBlocking().exchange('/traced/blocking/customised/name', String)

        then:
        conditions.eventually {
            reporter.spans.any { it.operationName == 'custom name' }
            nrOfStartedSpans > 0
            nrOfFinishedSpans == nrOfStartedSpans
        }
    }

    void 'test retried HTTP request - should contain tracing headers only once'() {
        expect:
        context.containsBean(Tracer)
        context.getBean(Tracer) instanceof JaegerTracer

        when:
        def exchange = client.exchange('/traced/need-retry', String)
        HttpResponse<String> response = Mono.from(exchange).retry(2).block()

        then:
        response
        response.body.get() == "1"
    }

    @Issue('https://github.com/micronaut-projects/micronaut-tracing/issues/279')
    void 'test netty client request and response logs use current reactive request trace id'() {
        given: 'a client that only this feature uses, so that its first request opens a new connection'
        TracedController.reactiveClientTraceIds.clear()
        ClientLogAppender.events.clear()
        def logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger('io.micronaut.http.client.netty.DefaultHttpClient')
        def previousLevel = logger.level
        def appender = new ClientLogAppender()
        appender.context = (LoggerContext) LoggerFactory.getILoggerFactory()
        appender.start()
        logger.addAppender(appender)
        logger.level = Level.TRACE

        when: 'the first request opens a connection and the next ones reuse it'
        new URL(embeddedServer.URL, '/traced/freshReactiveClient/Fresh').text
        new URL(embeddedServer.URL, '/traced/freshReactiveClient/John').text
        new URL(embeddedServer.URL, '/traced/freshReactiveClient/Jane').text

        then:
        new PollingConditions(timeout: 5).eventually {
            TracedController.reactiveClientTraceIds.size() == 3
            !TracedController.reactiveClientTraceIds.contains(null)
            TracedController.reactiveClientTraceIds.toSet().size() == 3
            clientRequestTraceId('/traced/hello/Fresh') == TracedController.reactiveClientTraceIds[0]
            clientResponseTraceId('/traced/hello/Fresh') == TracedController.reactiveClientTraceIds[0]
            clientRequestTraceId('/traced/hello/John') == TracedController.reactiveClientTraceIds[1]
            clientResponseTraceId('/traced/hello/John') == TracedController.reactiveClientTraceIds[1]
            clientRequestTraceId('/traced/hello/Jane') == TracedController.reactiveClientTraceIds[2]
            clientResponseTraceId('/traced/hello/Jane') == TracedController.reactiveClientTraceIds[2]
        }

        cleanup:
        logger?.level = previousLevel
        if (logger && appender) {
            logger.detachAppender(appender)
            appender.stop()
        }
    }

    private long getJaegerMetric(String name, Map tags = [:]) {
        context.getBean(InMemoryMetricsFactory).getCounter('jaeger_tracer_' + name, tags)
    }

    private long getNrOfFinishedSpans() {
        getJaegerMetric('finished_spans')
    }

    private long getNrOfStartedSpans() {
        getJaegerMetric('started_spans', ['sampled': 'y'])
    }

    @Controller('/traced')
    static class TracedController {

        @Inject
        Tracer spanCustomizer

        @Inject
        TracedClient tracedClient

        @Inject
        FreshTracedClient freshTracedClient

        static final List<String> reactiveClientTraceIds = new CopyOnWriteArrayList<>()

        boolean failed

        @Get('/hello/{name}')
        String hello(String name) {
            spanCustomizer.activeSpan()?.setTag('foo', 'bar')
            return name
        }

        @Get('/blocking/hello/{name}')
        @ExecuteOn(TaskExecutors.IO)
        String blockingHello(String name) {
            spanCustomizer.activeSpan()?.setTag('foo', 'bar')
            return name
        }

        @Get('/response-reactive/{name}')
        HttpResponse<Publisher<String>> responseRx(String name) {
            return HttpResponse.ok(Publishers.map(Mono.fromCallable({ ->
                spanCustomizer.activeSpan()?.setTag('foo', 'bar')
                return name
            }), { String n -> n }))
        }

        @Get('/reactive/{name}')
        @SingleResult
        Publisher<String> reactive(String name) {
            Mono.fromCallable({ ->
                spanCustomizer.activeSpan()?.setTag('foo', 'bar')
                return name
            }).subscribeOn(Schedulers.boundedElastic())
        }

        @Get('/error/{name}')
        String error(String name) {
            throw new RuntimeException('bad')
        }

        @Get('/blocking/error/{name}')
        @ExecuteOn(TaskExecutors.IO)
        String blockingError(String name) {
            throw new RuntimeException('bad')
        }

        @Get('/reactiveError/{name}')
        @SingleResult
        Publisher<String> reactiveError(String name) {
            Mono.defer { Mono.just(error(name)) }
        }

        @ExecuteOn(TaskExecutors.BLOCKING)
        @Get('/nested/{name}')
        String nested(String name) {
            tracedClient.hello(name)
        }

        @Get('/blocking/nested/{name}')
        @ExecuteOn(BLOCKING)
        String blockingNested(String name) {
            tracedClient.blockingHello(name)
        }

        @ExecuteOn(TaskExecutors.BLOCKING)
        @ContinueSpan
        @Get('/continued/{name}')
        String continued(String name) {
            tracedClient.continued(name)
        }

        @ExecuteOn(BLOCKING)
        @ContinueSpan
        @Get('/blocking/continued/{name}')
        String blockingContinued(String name) {
            tracedClient.blockingContinued(name)
        }

        @ExecuteOn(BLOCKING)
        @ContinueSpan
        @Get('/continueRx/{name}')
        Publisher<String> continuedRx(String name) {
            tracedClient.continuedRx(name)
        }

        @ExecuteOn(BLOCKING)
        @Get('/nestedError/{name}')
        String nestedError(String name) {
            tracedClient.error(name)
        }

        @Get('/blocking/nestedError/{name}')
        @ExecuteOn(BLOCKING)
        String blockingNestedError(String name) {
            tracedClient.blockingError(name)
        }

        @Get('/customised/name')
        String customisedName() {
            spanCustomizer.activeSpan()?.operationName = 'custom name'
            'response'
        }

        @Get('/blocking/customised/name')
        @ExecuteOn(TaskExecutors.IO)
        String blockingCustomisedName() {
            spanCustomizer.activeSpan()?.operationName = 'custom name'
            'response'
        }

        @Get('/nestedReactive/{name}')
        @SingleResult
        Publisher<String> nestedReactive(String name) {
            spanCustomizer.activeSpan()?.setBaggageItem('foo', 'bar')
            Flux.from(tracedClient.continuedRx(name))
                    .flatMap({ String res ->
                        assert spanCustomizer.activeSpan()?.getBaggageItem('foo') == 'bar'
                        return tracedClient.nestedReactive2(res)
                    })
        }

        @Get('/nestedReactive2/{name}')
        @SingleResult
        Publisher<Integer> nestedReactive2(String name) {
            assert spanCustomizer.activeSpan()?.getBaggageItem('foo') == 'bar'
            Mono.just(10)
        }

        @Get('/reactiveClient/{name}')
        @SingleResult
        Publisher<String> reactiveClient(String name) {
            reactiveClientTraceIds.add(spanCustomizer.activeSpan()?.context()?.toTraceId())
            tracedClient.continuedRx(name)
        }

        @Get('/freshReactiveClient/{name}')
        @SingleResult
        Publisher<String> freshReactiveClient(String name) {
            reactiveClientTraceIds.add(spanCustomizer.activeSpan()?.context()?.toTraceId())
            freshTracedClient.hello(name)
        }

        @Get('/quota-error')
        @SingleResult
        Publisher<String> quotaError() {
            Mono.error(new QuotaException('retry later'))
        }

        @Get('/delayed-error/{duration}')
        @SingleResult
        Publisher<Object> delayedError(Duration duration) {
            Mono.error(new RuntimeException('delayed error'))
                    .delaySubscription(Duration.of(duration.toMillis(), MILLIS))
        }

        @Get("/need-retry")
        String needRetry(HttpRequest req) {
            if (!failed) {
                failed = true
                throw new QuotaException('retry later')
            }
           req.headers.getAll("uber-trace-id").size()
        }

        @Error(QuotaException)
        HttpResponse<?> handleQuotaError(QuotaException e) {
            HttpResponse.status(TOO_MANY_REQUESTS, e.message)
        }
    }

    @Singleton
    static class InternalWorker {

        @Inject
        TracedClient tracedClient

        @NewSpan('transform')
        Mono<String> transform(String input) {
            Mono.just(input.trim())
                    .flatMap { s -> Mono.from(tracedClient.continuedRx(s)) }
                    .map { "($it)".toString() }
        }

        @NewSpan('transform')
        Mono<String> transformClientFirst(String input) {
            Mono.from(tracedClient.continuedRx(input.trim()))
                    .map { "($it)".toString() }
        }
    }

    @Controller('/future')
    static class FutureController {

        @Inject
        InternalWorker internalWorker

        @Get('/toFuture/{input}')
        CompletableFuture<String> toFuture(String input) {
            internalWorker.transform(input).toFuture()
        }

        @Get('/mono/{input}')
        Mono<String> mono(String input) {
            internalWorker.transform(input)
        }

        @Get('/clientFirstFuture/{input}')
        CompletableFuture<String> clientFirstFuture(String input) {
            internalWorker.transformClientFirst(input).toFuture()
        }

        @Get('/clientFirstMono/{input}')
        Mono<String> clientFirstMono(String input) {
            internalWorker.transformClientFirst(input)
        }
    }

    static class QuotaException extends RuntimeException {
        QuotaException(String message) {
            super(message)
        }
    }

    /**
     * A client with its own connection pool (its path differs from that of {@link TracedClient}), used by one
     * feature only.
     */
    @Client('/')
    static interface FreshTracedClient {

        @Get('/traced/hello/{name}')
        @SingleResult
        Publisher<String> hello(String name)
    }

    @Client('/traced')
    static interface TracedClient {

        @Get('/hello/{name}')
        String hello(String name)

        @Get('/blocking/hello/{name}')
        String blockingHello(String name)

        @Get('/error/{name}')
        String error(String name)

        @Get('/blocking/error/{name}')
        String blockingError(String name)

        @Get('/hello/{name}')
        String continued(String name)

        @Get('/blocking/hello/{name}')
        String blockingContinued(String name)

        @Get('/hello/{name}')
        @SingleResult
        Publisher<String> continuedRx(String name)

        @Get('/nestedReactive2/{name}')
        @SingleResult
        Publisher<String> nestedReactive2(String name)
    }

    private List<ILoggingEvent> getClientRequestEvents() {
        ClientLogAppender.events.findAll {
            it.formattedMessage.contains('Sending HTTP GET') && it.formattedMessage.contains('/traced/hello/')
        }
    }

    private String clientRequestTraceId(String path) {
        clientRequestEvents.find { it.formattedMessage.contains(path) }?.mdcPropertyMap?.get('traceId')
    }

    private List<ILoggingEvent> getClientResponseEvents() {
        ClientLogAppender.events.findAll {
            it.formattedMessage.contains('HTTP Client Response Received') && it.formattedMessage.contains('/traced/hello/')
        }
    }

    private String clientResponseTraceId(String path) {
        clientResponseEvents.find { it.formattedMessage.contains(path) }?.mdcPropertyMap?.get('traceId')
    }

    static class ClientLogAppender extends AppenderBase<ILoggingEvent> {

        static final List<ILoggingEvent> events = new CopyOnWriteArrayList<>()

        @Override
        protected void append(ILoggingEvent eventObject) {
            // capture the MDC on the logging thread, rather than whenever another appender happens to read it
            eventObject.prepareForDeferredProcessing()
            events.add(eventObject)
        }
    }
}
