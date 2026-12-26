package io.micronaut.tracing.docs

import io.micronaut.context.annotation.Property
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.micronaut.tracing.opentelemetry.inspector.TraceInspector
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.trace.StatusCode
import org.junit.jupiter.api.Assertions.{assertEquals, assertTrue}
import org.junit.jupiter.api.{BeforeEach, Test}

import java.time.{Duration, Instant}

// The inspector is only enabled by default in the dev environment
@Property(name = "tracing.opentelemetry.inspector.enabled", value = "true")
@MicronautTest(startApplication = false)
class SlowErrorTracesTest(
  openTelemetry: OpenTelemetry,
  traceInspector: TraceInspector,
  slowErrorTraces: SlowErrorTraces
):

  @BeforeEach
  def clearTraces(): Unit = traceInspector.clear()

  @Test
  def findsTheSlowTracesWithAnError(): Unit =
    endSpan("slow-error", Duration.ofSeconds(1), error = true)
    endSpan("fast-error", Duration.ofMillis(10), error = true)
    endSpan("slow-ok", Duration.ofSeconds(1), error = false)

    val traces = slowErrorTraces.find()

    assertEquals(List("slow-error"), traces.map(_.name))
    assertTrue(traces.head.error)
    assertEquals(1, traces.head.spanCount)

  private def endSpan(name: String, duration: Duration, error: Boolean): Unit =
    val end = Instant.now()
    val span = openTelemetry.getTracer("test")
      .spanBuilder(name).setNoParent().setStartTimestamp(end.minus(duration)).startSpan()
    if error then span.setStatus(StatusCode.ERROR)
    span.end(end)
