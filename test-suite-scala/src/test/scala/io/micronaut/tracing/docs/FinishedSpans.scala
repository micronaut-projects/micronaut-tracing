package io.micronaut.tracing.docs

import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.data.SpanData

import scala.annotation.tailrec
import scala.jdk.CollectionConverters.*

/** Some spans finish after the call that the test makes, so the tests wait for them. */
extension (exporter: InMemorySpanExporter)

  def awaitSpan(description: String)(matches: SpanData => Boolean): SpanData =
    val deadline = System.currentTimeMillis() + 10_000

    @tailrec
    def find(): SpanData =
      exporter.getFinishedSpanItems.asScala.find(matches) match
        case Some(span) => span
        case None if System.currentTimeMillis() >= deadline => throw AssertionError(s"No $description")
        case None =>
          Thread.sleep(20)
          find()

    find()
