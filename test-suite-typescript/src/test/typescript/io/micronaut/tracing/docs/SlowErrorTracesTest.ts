import { Property } from "java:io.micronaut.context.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { TraceInspector } from "java:io.micronaut.tracing.opentelemetry.inspector";
import { OpenTelemetry } from "java:io.opentelemetry.api";
import { StatusCode } from "java:io.opentelemetry.api.trace";
import { Inject } from "java:jakarta.inject";
import { Duration, Instant } from "java:java.time";
import { Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { SlowErrorTraces } from "./SlowErrorTraces";

// The inspector is only enabled by default in the dev environment
@Property({ name: "tracing.opentelemetry.inspector.enabled", value: "true" })
@MicronautTest({ startApplication: false })
export class SlowErrorTracesTest {

    @Inject
    private openTelemetry!: OpenTelemetry;

    @Inject
    private traceInspector!: TraceInspector;

    @Inject
    private slowErrorTraces!: SlowErrorTraces;

    @BeforeEach
    clearTraces(): void {
        this.traceInspector.clear();
    }

    @Test
    findsTheSlowTracesWithAnError(): void {
        this.endSpan("slow-error", Duration.ofSeconds(1), true);
        this.endSpan("fast-error", Duration.ofMillis(10), true);
        this.endSpan("slow-ok", Duration.ofSeconds(1), false);

        const traces = this.slowErrorTraces.find();

        Assertions.assertEquals(1, traces.size());
        const trace = traces.get(0);
        Assertions.assertEquals("slow-error", trace.name());
        Assertions.assertTrue(trace.error());
        Assertions.assertEquals(1, trace.spanCount());
    }

    private endSpan(name: string, duration: Duration, error: boolean): void {
        const end = Instant.now();
        const span = this.openTelemetry.getTracer("test").spanBuilder(name).setNoParent()
            .setStartTimestamp(end.minus(duration)).startSpan();
        if (error) {
            span.setStatus(StatusCode.ERROR);
        }
        span.end(end);
    }
}
