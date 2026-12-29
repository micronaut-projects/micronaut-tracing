package io.micronaut.tracing.docs

// tag::imports[]
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.micronaut.tracing.opentelemetry.test.TestSpans
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.sdk.testing.assertj.OpenTelemetryAssertions.assertThat
import org.junit.jupiter.api.Test

import scala.util.Using
// end::imports[]

// tag::clazz[]
@MicronautTest // <1>
class TestSpansExampleTest(
  helloService: HelloService,
  openTelemetry: OpenTelemetry,
  spans: TestSpans // <2>
):

  @Test
  def helloCreatesASpan(): Unit =
    helloService.hello("Fred")

    assertThat(spans.spanNamed("HelloService.hello#hello-world")) // <3>
      .hasKind(SpanKind.INTERNAL)
      .hasAttribute(stringKey("person.name"), "Fred")

  @Test
  def helloContinuesTheCurrentTrace(): Unit =
    val outer = openTelemetry.getTracer("test").spanBuilder("outer").startSpan()
    try Using.resource(outer.makeCurrent())(_ => helloService.hello("Fred"))
    finally outer.end()

    spans.awaitSpans(2) // <4>
    spans.assertTraces().hasTracesSatisfyingExactly(trace => trace.hasSpansSatisfyingExactly( // <5>
      span => span.hasName("outer").hasNoParent(),
      span => span.hasName("HelloService.hello#hello-world").hasParent(spans.spanNamed("outer"))
    ))
// end::clazz[]
