package io.micronaut.tracing.docs

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{BeforeEach, Test}

import scala.util.Using

@MicronautTest
class HelloServiceTest(helloService: HelloService, openTelemetry: OpenTelemetry, exporter: InMemorySpanExporter):

  @BeforeEach
  def resetExporter(): Unit = exporter.reset()

  @Test
  def newSpanCreatesASpanWithTheTaggedArgument(): Unit =
    assertEquals("Hello Fred", helloService.hello("Fred"))

    val spans = exporter.getFinishedSpanItems
    assertEquals(1, spans.size)
    val span = spans.get(0)
    assertEquals("HelloService.hello#hello-world", span.getName)
    assertEquals(SpanKind.INTERNAL, span.getKind)
    assertEquals("Fred", span.getAttributes.get(stringKey("person.name")))

  @Test
  def continueSpanAddsTheTagOfTheNestedCallToTheSpan(): Unit =
    helloService.hello("Fred")

    val span = exporter.getFinishedSpanItems.get(0)
    assertEquals("Hello Fred", span.getAttributes.get(stringKey("hello.greeting")))

  @Test
  def continueSpanTagsTheCurrentSpan(): Unit =
    val outer = openTelemetry.getTracer("test").spanBuilder("outer").startSpan()
    try Using.resource(outer.makeCurrent())(_ => assertEquals("Hi", helloService.greet("Hi")))
    finally outer.end()

    val spans = exporter.getFinishedSpanItems
    assertEquals(1, spans.size)
    assertEquals("outer", spans.get(0).getName)
    assertEquals("Hi", spans.get(0).getAttributes.get(stringKey("hello.greeting")))
