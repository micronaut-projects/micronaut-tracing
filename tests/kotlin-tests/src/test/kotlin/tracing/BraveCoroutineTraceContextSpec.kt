package tracing

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.runtime.server.EmbeddedServer
import io.micronaut.tracing.annotation.NewSpan
import io.opentracing.Tracer
import jakarta.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import zipkin2.Span
import zipkin2.reporter.Reporter
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Re-tests micronaut-tracing#940 with the configuration of the report: Brave with the Zipkin reporter, through the
 * Brave OpenTracing adapter and the Brave HTTP instrumentation.
 */
class BraveCoroutineTraceContextSpec {

    private lateinit var server: EmbeddedServer
    private lateinit var client: HttpClient
    private lateinit var reporter: InMemoryZipkinReporter

    @BeforeEach
    fun setup() {
        server = ApplicationContext.builder(
            mapOf(
                "coroutinebrave.enabled" to "true",
                "otel.enabled" to "false",
                "tracing.zipkin.enabled" to "true",
                "tracing.zipkin.sampler.probability" to "1",
                "micronaut.http.client.read-timeout" to "30s"
            )
        ).singletons(InMemoryZipkinReporter()).run(EmbeddedServer::class.java)
        client = HttpClient.create(server.url)
        reporter = server.applicationContext.getBean(InMemoryZipkinReporter::class.java)
    }

    @AfterEach
    fun cleanup() {
        client.close()
        server.stop()
    }

    @Test
    fun `issue 940 - Brave NewSpan suspend functions and downstream client call stay in one trace`() {
        val response = client.toBlocking().retrieve("/coroutine-brave/async-bar", String::class.java)
        val (routineSpanIdSeen, downstreamTraceId) = response.split(",")

        val spans = awaitSpans(6)
        // Zipkin lower-cases the span names
        val serverSpan = spans.single { it.kind() == Span.Kind.SERVER && it.name().contains("async-bar") }
        val asyncBar = spans.single { it.name().endsWith("asyncbar") }
        val someAsyncWork = spans.single { it.name().endsWith("someasyncwork") }
        val someRoutineWork = spans.single { it.name().endsWith("someroutinework") }
        val clientSpan = spans.single { it.kind() == Span.Kind.CLIENT }
        val downstreamServer = spans.single { it.kind() == Span.Kind.SERVER && it.name().contains("downstream") }

        assertEquals(1, spans.map { it.traceId() }.toSet().size, "all spans must be in one trace: $spans")
        assertEquals(serverSpan.traceId(), downstreamTraceId)
        assertEquals(serverSpan.id(), asyncBar.parentId())
        assertEquals(asyncBar.id(), someAsyncWork.parentId())
        assertEquals(someAsyncWork.id(), someRoutineWork.parentId())
        assertEquals(someRoutineWork.id(), routineSpanIdSeen, "tracer.activeSpan() inside @NewSpan suspend fun after delay")
        assertEquals(someAsyncWork.id(), clientSpan.parentId())
        // Brave joins the server side of a request to the client span: both report the same span id
        assertEquals(clientSpan.id(), downstreamServer.id(), "the downstream server span continues the client span")
        assertEquals(true, downstreamServer.shared(), "the downstream server span is the shared side of the client span")
    }

    private fun awaitSpans(min: Int): List<Span> {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && reporter.spans.size < min) {
            Thread.sleep(50)
        }
        Thread.sleep(200)
        val spans = reporter.spans.toList()
        assertTrue(spans.size >= min, "expected at least $min spans but got ${spans.size}: $spans")
        return spans
    }
}

/**
 * Keeps the reported Zipkin spans in memory.
 */
class InMemoryZipkinReporter : Reporter<Span> {

    val spans: MutableList<Span> = CopyOnWriteArrayList()

    override fun report(span: Span) {
        spans.add(span)
    }
}

@Requires(property = "coroutinebrave.enabled")
@Controller("/coroutine-brave")
open class BraveCoroutineTraceController(
    private val tracer: Tracer,
    private val service: BraveCoroutineTraceService
) {

    @NewSpan
    @Get("/async-bar")
    open suspend fun asyncBar(): String = service.someAsyncWork()

    @Get("/downstream")
    open suspend fun downstream(): String {
        delay(5)
        return tracer.activeSpan()?.context()?.toTraceId() ?: "none"
    }
}

@Requires(property = "coroutinebrave.enabled")
@Singleton
open class BraveCoroutineTraceService(
    private val tracer: Tracer,
    private val downstreamClient: BraveCoroutineTraceDownstreamClient
) {

    @NewSpan
    open suspend fun someAsyncWork(): String = withContext(Dispatchers.Default) {
        delay(50)
        val routineSpanId = someRoutineWork()
        val downstreamTraceId = downstreamClient.downstream()
        "$routineSpanId,$downstreamTraceId"
    }

    @NewSpan
    open suspend fun someRoutineWork(): String = withContext(Dispatchers.Default) {
        delay(20)
        tracer.activeSpan()?.context()?.toSpanId() ?: "none"
    }
}

@Requires(property = "coroutinebrave.enabled")
@Client("/coroutine-brave")
interface BraveCoroutineTraceDownstreamClient {

    @Get("/downstream")
    suspend fun downstream(): String
}
