package io.micronaut.tracing.docs

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import org.junit.jupiter.api.Assertions.{assertEquals, assertTrue}
import org.junit.jupiter.api.{BeforeEach, Test}

import scala.util.Using

@MicronautTest
class OrderServiceTest(orderService: OrderService, openTelemetry: OpenTelemetry, exporter: InMemorySpanExporter):

  @BeforeEach
  def resetExporter(): Unit = exporter.reset()

  @Test
  def addingSpanAttributesAddsTheAttributeToTheCurrentSpan(): Unit =
    val outer = openTelemetry.getTracer("test").spanBuilder("outer").startSpan()
    try Using.resource(outer.makeCurrent())(_ => assertEquals("processed 42", orderService.process("42")))
    finally outer.end()

    val spans = exporter.getFinishedSpanItems
    assertEquals(1, spans.size)
    assertEquals("outer", spans.get(0).getName)
    assertEquals("42", spans.get(0).getAttributes.get(stringKey("order.id")))

  @Test
  def addingSpanAttributesCreatesNoSpan(): Unit =
    assertEquals("processed 42", orderService.process("42"))

    assertTrue(exporter.getFinishedSpanItems.isEmpty)
