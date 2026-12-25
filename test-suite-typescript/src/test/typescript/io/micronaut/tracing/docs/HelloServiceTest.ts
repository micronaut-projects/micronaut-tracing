import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { OpenTelemetry } from "java:io.opentelemetry.api";
import { SpanKind } from "java:io.opentelemetry.api.trace";
import { InMemorySpanExporter } from "java:io.opentelemetry.sdk.testing.exporter";
import { Inject } from "java:jakarta.inject";
import { Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { HelloService } from "./HelloService";
import { attribute } from "./spans";

@MicronautTest
export class HelloServiceTest {

    @Inject
    private helloService!: HelloService;

    @Inject
    private openTelemetry!: OpenTelemetry;

    @Inject
    private exporter!: InMemorySpanExporter;

    @BeforeEach
    resetExporter(): void {
        this.exporter.reset();
    }

    @Test
    newSpanCreatesASpanWithTheTaggedArgument(): void {
        Assertions.assertEquals("Hello Fred", this.helloService.hello("Fred"));

        const spans = this.exporter.getFinishedSpanItems();
        Assertions.assertEquals(1, spans.size());
        const span = spans.get(0);
        Assertions.assertEquals("HelloService.hello#hello-world", span.getName());
        Assertions.assertEquals(SpanKind.INTERNAL, span.getKind());
        Assertions.assertEquals("Fred", attribute(span, "person.name"));
    }

    @Test
    continueSpanAddsTheTagOfTheNestedCallToTheSpan(): void {
        this.helloService.hello("Fred");

        Assertions.assertEquals("Hello Fred", attribute(this.exporter.getFinishedSpanItems().get(0), "hello.greeting"));
    }

    @Test
    continueSpanTagsTheCurrentSpan(): void {
        const outer = this.openTelemetry.getTracer("test").spanBuilder("outer").startSpan();
        const scope = outer.makeCurrent();
        try {
            Assertions.assertEquals("Hi", this.helloService.greet("Hi"));
        } finally {
            scope.close();
            outer.end();
        }

        const spans = this.exporter.getFinishedSpanItems();
        Assertions.assertEquals(1, spans.size());
        Assertions.assertEquals("outer", spans.get(0).getName());
        Assertions.assertEquals("Hi", attribute(spans.get(0), "hello.greeting"));
    }
}
