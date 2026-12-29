package io.micronaut.tracing.docs

import io.micronaut.context.annotation.Property
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import org.junit.jupiter.api.Assertions.{assertEquals, assertFalse}
import org.junit.jupiter.api.Test

@Property(name = "spec.name", value = "ReportJobTest")
@Property(name = "tracing.opentelemetry.test.reset-before-each", value = "false") // the job runs at startup
@MicronautTest(startApplication = false)
class ReportJobTest(exporter: InMemorySpanExporter):

  @Test
  def eachRunOfTheScheduledMethodIsARootSpan(): Unit =
    val span = exporter.awaitSpan("span named ReportJob.generate")(_.getName == "ReportJob.generate")

    assertEquals(SpanKind.INTERNAL, span.getKind)
    assertFalse(span.getParentSpanContext.isValid)
    assertEquals(classOf[ReportJob].getName + ".generate", span.getAttributes.get(stringKey("code.function.name")))
    assertEquals("5m", span.getAttributes.get(stringKey("micronaut.scheduled.fixed_delay")))
