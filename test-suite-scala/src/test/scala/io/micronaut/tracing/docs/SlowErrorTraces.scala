package io.micronaut.tracing.docs

// tag::imports[]
import io.micronaut.tracing.opentelemetry.inspector.{TraceInspector, TraceQuery, TraceSummary}
import jakarta.inject.Singleton

import java.time.Duration
import scala.jdk.CollectionConverters.*
// end::imports[]

// tag::clazz[]
@Singleton
class SlowErrorTraces(traceInspector: TraceInspector): // <1>

  def find(): List[TraceSummary] =
    traceInspector.traces(TraceQuery.builder() // <2>
      .errorsOnly(true)
      .minDuration(Duration.ofMillis(500))
      .limit(10)
      .build()).asScala.toList
// end::clazz[]
