package io.micronaut.tracing.docs

//tag::imports[]
import io.micronaut.context.annotation.Factory
import io.micronaut.tracing.opentelemetry.OpenTelemetryBuilderCustomizer
import io.opentelemetry.sdk.metrics.{Aggregation, InstrumentSelector, InstrumentType, View}
import jakarta.inject.Singleton
//end::imports[]

//tag::histogramViewCustomizer[]
@Factory
class OpenTelemetryBuilderCustomizerExample:

  private val histogramBoundaries = java.util.List.of[java.lang.Double](1.0, 5.0, 10.0)

  @Singleton
  def histogramViewCustomizer(): OpenTelemetryBuilderCustomizer =
    builder =>
      builder.addMeterProviderCustomizer { (meterProviderBuilder, configProperties) =>
        meterProviderBuilder.registerView(
          InstrumentSelector.builder()
            .setType(InstrumentType.HISTOGRAM)
            .setName("http.server.request.duration")
            .build(),
          View.builder()
            .setAggregation(Aggregation.explicitBucketHistogram(histogramBoundaries))
            .build()
        )
      }
//end::histogramViewCustomizer[]
