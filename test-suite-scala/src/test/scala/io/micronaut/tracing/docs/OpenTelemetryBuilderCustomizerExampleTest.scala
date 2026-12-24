package io.micronaut.tracing.docs

import io.micronaut.context.annotation.Property
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader
import org.junit.jupiter.api.Assertions.{assertEquals, assertTrue}
import org.junit.jupiter.api.Test

import scala.jdk.CollectionConverters.*

// The InMemoryMetricReader is registered by micronaut-tracing-opentelemetry-test
@Property(name = "spec.name", value = "OpenTelemetryBuilderCustomizerExampleTest")
@MicronautTest(startApplication = false)
class OpenTelemetryBuilderCustomizerExampleTest(openTelemetry: OpenTelemetry, metricReader: InMemoryMetricReader):

  private val histogramName = "http.server.request.duration"

  @Test
  def theCustomizerRegistersTheHistogramView(): Unit =
    val histogram = openTelemetry.getMeter("test").histogramBuilder(histogramName).build()
    histogram.record(0.5)
    histogram.record(6.0)

    val metric = metricReader.collectAllMetrics().asScala.find(_.getName == histogramName)
    assertTrue(metric.isDefined)
    val point = metric.get.getHistogramData.getPoints.iterator().next()
    assertEquals(java.util.List.of(1.0, 5.0, 10.0), point.getBoundaries)
    assertEquals(java.util.List.of(1L, 0L, 1L, 0L), point.getCounts)
