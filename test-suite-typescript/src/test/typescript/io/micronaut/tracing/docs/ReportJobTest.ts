import { Property } from "java:io.micronaut.context.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { SpanKind } from "java:io.opentelemetry.api.trace";
import { InMemorySpanExporter } from "java:io.opentelemetry.sdk.testing.exporter";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { attribute, awaitSpan } from "./spans";

@Property({ name: "spec.name", value: "ReportJobTest" })
@Property({ name: "tracing.opentelemetry.test.reset-before-each", value: "false" }) // the job runs at startup
@MicronautTest({ startApplication: false })
export class ReportJobTest {

    @Inject
    private exporter!: InMemorySpanExporter;

    @Test
    async eachRunOfTheScheduledMethodIsARootSpan(): Promise<void> {
        const span = await awaitSpan(this.exporter, s => s.getName() === "ReportJob.generate");

        Assertions.assertEquals(SpanKind.INTERNAL, span.getKind());
        Assertions.assertFalse(span.getParentSpanContext().isValid());
        Assertions.assertEquals("io.micronaut.tracing.docs.ReportJob.generate", attribute(span, "code.function.name"));
        Assertions.assertEquals("5m", attribute(span, "micronaut.scheduled.fixed_delay"));
    }
}
