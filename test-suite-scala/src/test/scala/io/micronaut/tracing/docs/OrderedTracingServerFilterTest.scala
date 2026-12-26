package io.micronaut.tracing.docs

import io.micronaut.context.annotation.{Property, Requires}
import io.micronaut.http.annotation.{Controller, Get}
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{BeforeEach, Test}

@Property(name = "spec.name", value = "OrderedTracingServerFilterTest")
@MicronautTest
class OrderedTracingServerFilterTest(@Client("/") client: HttpClient, exporter: InMemorySpanExporter):

  @BeforeEach
  def resetExporter(): Unit = exporter.reset()

  @Test
  def theFilterRecordsToTheServerSpanInRequestAndResponseFilters(): Unit =
    assertEquals("Hello", client.toBlocking.retrieve("/api/hello"))

    // the server span is finished after the response filters ran, which may happen after the client got the response
    val serverSpan = exporter.awaitSpan("server span")(_.getKind == SpanKind.SERVER)
    assertEquals("GET /api/hello", serverSpan.getName)
    assertEquals("value", serverSpan.getAttributes.get(stringKey("example.attribute")))
    assertEquals("value", serverSpan.getAttributes.get(stringKey("example.response.attribute")))

@Controller("/api")
@Requires(property = "spec.name", value = "OrderedTracingServerFilterTest")
class HelloController:

  @Get("/hello")
  def hello(): String = "Hello"
