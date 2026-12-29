import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { OpenTelemetry } from "java:io.opentelemetry.api";
import { InMemorySpanExporter } from "java:io.opentelemetry.sdk.testing.exporter";
import { Inject } from "java:jakarta.inject";
import { Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { OrderService } from "./OrderService";
import { attribute } from "./spans";

@MicronautTest
export class OrderServiceTest {

    @Inject
    private orderService!: OrderService;

    @Inject
    private openTelemetry!: OpenTelemetry;

    @Inject
    private exporter!: InMemorySpanExporter;

    @BeforeEach
    resetExporter(): void {
        this.exporter.reset();
    }

    @Test
    addingSpanAttributesAddsTheAttributeToTheCurrentSpan(): void {
        const outer = this.openTelemetry.getTracer("test").spanBuilder("outer").startSpan();
        const scope = outer.makeCurrent();
        try {
            Assertions.assertEquals("processed 42", this.orderService.process("42"));
        } finally {
            scope.close();
            outer.end();
        }

        const spans = this.exporter.getFinishedSpanItems();
        Assertions.assertEquals(1, spans.size());
        Assertions.assertEquals("outer", spans.get(0).getName());
        Assertions.assertEquals("42", attribute(spans.get(0), "order.id"));
    }

    @Test
    addingSpanAttributesCreatesNoSpan(): void {
        Assertions.assertEquals("processed 42", this.orderService.process("42"));

        Assertions.assertTrue(this.exporter.getFinishedSpanItems().isEmpty());
    }
}
