import { Property, Requires } from "java:io.micronaut.context.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { NewSpan } from "java:io.micronaut.tracing.annotation";
import { Span } from "java:io.opentelemetry.api.trace";
import { InMemorySpanExporter } from "java:io.opentelemetry.sdk.testing.exporter";
import { Inject, Singleton } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { attribute } from "./spans";

const PAUSE = 50;

@Requires({ property: "spec.name", value: "AsyncSpanTest" })
@Singleton
export class SlowService {

    @NewSpan("slow")
    async work(): Promise<string> {
        const before = Span.current().getSpanContext().getSpanId();
        await new Promise(resolve => setTimeout(resolve, PAUSE));
        Span.current().setAttribute("after.await", "yes");
        Assertions.assertEquals(before, Span.current().getSpanContext().getSpanId());
        return "done";
    }
}

@Property({ name: "spec.name", value: "AsyncSpanTest" })
@MicronautTest({ startApplication: false })
export class AsyncSpanTest {

    @Inject
    private slowService!: SlowService;

    @Inject
    private exporter!: InMemorySpanExporter;

    @Test
    async theSpanOfAnAsyncMethodIsCurrentAfterAnAwaitAndEndsWithItsPromise(): Promise<void> {
        const result = this.slowService.work();
        Assertions.assertTrue(this.exporter.getFinishedSpanItems().isEmpty());

        Assertions.assertEquals("done", await result);

        const spans = this.exporter.getFinishedSpanItems();
        Assertions.assertEquals(1, spans.size());
        Assertions.assertEquals("SlowService.work#slow", spans.get(0).getName());
        Assertions.assertEquals("yes", attribute(spans.get(0), "after.await"));
        // a timer may fire up to a few milliseconds early
        Assertions.assertTrue(spans.get(0).getEndEpochNanos() - spans.get(0).getStartEpochNanos() >= (PAUSE - 10) * 1_000_000);
    }
}
