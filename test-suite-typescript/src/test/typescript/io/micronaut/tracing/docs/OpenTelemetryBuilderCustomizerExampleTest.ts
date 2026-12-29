import { Property } from "java:io.micronaut.context.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { OpenTelemetry } from "java:io.opentelemetry.api";
import { InMemoryMetricReader } from "java:io.opentelemetry.sdk.testing.exporter";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";

const HISTOGRAM_NAME = "http.server.request.duration";

// The InMemoryMetricReader is registered by micronaut-tracing-opentelemetry-test
@Property({ name: "spec.name", value: "OpenTelemetryBuilderCustomizerExampleTest" })
@MicronautTest({ startApplication: false })
export class OpenTelemetryBuilderCustomizerExampleTest {

    @Inject
    private openTelemetry!: OpenTelemetry;

    @Inject
    private metricReader!: InMemoryMetricReader;

    @Test
    theCustomizerRegistersTheHistogramView(): void {
        const histogram = this.openTelemetry.getMeter("test").histogramBuilder(HISTOGRAM_NAME).build();

        histogram.record(0.5);
        histogram.record(6.0);
        const metric = this.metricReader.collectAllMetrics().stream()
            .filter(data => data.getName() === HISTOGRAM_NAME)
            .findFirst()
            .get();

        const [point] = metric.getHistogramData().getPoints();
        Assertions.assertEquals("[1.0, 5.0, 10.0]", point.getBoundaries().toString());
        Assertions.assertEquals("[1, 0, 1, 0]", point.getCounts().toString());
    }
}
