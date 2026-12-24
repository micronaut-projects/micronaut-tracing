// tag::imports[]
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { TestSpans } from "java:io.micronaut.tracing.opentelemetry.test";
import { OpenTelemetry } from "java:io.opentelemetry.api";
import { AttributeKey } from "java:io.opentelemetry.api.common";
import { SpanKind } from "java:io.opentelemetry.api.trace";
import { OpenTelemetryAssertions, SpanDataAssert, TraceAssert } from "java:io.opentelemetry.sdk.testing.assertj";
import { Inject } from "java:jakarta.inject";
import { Test } from "java:org.junit.jupiter.api";
import { HelloService } from "./HelloService";
// end::imports[]

// tag::clazz[]
@MicronautTest // <1>
export class TestSpansExampleTest {

    @Inject
    private helloService!: HelloService;

    @Inject
    private openTelemetry!: OpenTelemetry;

    @Inject
    private spans!: TestSpans; // <2>

    @Test
    helloCreatesASpan(): void {
        this.helloService.hello("Fred");

        OpenTelemetryAssertions.assertThat(this.spans.spanNamed("HelloService.hello#hello-world")) // <3>
            .hasKind(SpanKind.INTERNAL)
            .hasAttribute(AttributeKey.stringKey("person.name"), "Fred");
    }

    @Test
    helloContinuesTheCurrentTrace(): void {
        const outer = this.openTelemetry.getTracer("test").spanBuilder("outer").startSpan();
        const scope = outer.makeCurrent();
        try {
            this.helloService.hello("Fred");
        } finally {
            scope.close();
            outer.end();
        }

        this.spans.awaitSpans(2); // <4>
        this.spans.assertTraces().hasTracesSatisfyingExactly((trace: TraceAssert) => trace.hasSpansSatisfyingExactly( // <5>
            (span: SpanDataAssert) => span.hasName("outer").hasNoParent(),
            (span: SpanDataAssert) => span.hasName("HelloService.hello#hello-world").hasParent(this.spans.spanNamed("outer"))
        ));
    }
}
// end::clazz[]
