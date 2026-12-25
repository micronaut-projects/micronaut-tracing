//tag::imports[]
import { OpenTelemetryBuilderCustomizer } from "java:io.micronaut.tracing.opentelemetry";
import { AutoConfiguredOpenTelemetrySdkBuilder } from "java:io.opentelemetry.sdk.autoconfigure";
import { Aggregation, InstrumentSelector, InstrumentType, View } from "java:io.opentelemetry.sdk.metrics";
import { Singleton } from "java:jakarta.inject";
import { DoubleStream } from "java:java.util.stream";
//end::imports[]

//tag::histogramViewCustomizer[]
// a List<Double> made by Java: the numbers of an array would arrive as Integer
const HISTOGRAM_BOUNDARIES = DoubleStream.of(1, 5, 10).boxed().toList();

@Singleton
export class OpenTelemetryBuilderCustomizerExample implements OpenTelemetryBuilderCustomizer {

    configure(builder: AutoConfiguredOpenTelemetrySdkBuilder): void {
        builder.addMeterProviderCustomizer(meterProviderBuilder => meterProviderBuilder.registerView(
            InstrumentSelector.builder()
                .setType(InstrumentType.HISTOGRAM)
                .setName("http.server.request.duration")
                .build(),
            View.builder()
                .setAggregation(Aggregation.explicitBucketHistogram(HISTOGRAM_BOUNDARIES))
                .build()
        ));
    }
}
//end::histogramViewCustomizer[]
