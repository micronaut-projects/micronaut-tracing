import { Property, Requires } from "java:io.micronaut.context.annotation";
import { Controller, Get } from "java:io.micronaut.http.annotation";
import { HttpClient } from "java:io.micronaut.http.client";
import { Client } from "java:io.micronaut.http.client.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { SpanKind } from "java:io.opentelemetry.api.trace";
import { InMemorySpanExporter } from "java:io.opentelemetry.sdk.testing.exporter";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { attribute, awaitSpan } from "./spans";

@Requires({ property: "spec.name", value: "OrderedTracingServerFilterTest" })
@Controller("/api")
export class HelloController {

    @Get("/hello")
    hello(): string {
        return "Hello";
    }
}

@Property({ name: "spec.name", value: "OrderedTracingServerFilterTest" })
@MicronautTest
export class OrderedTracingServerFilterTest {

    @Inject
    @Client("/")
    private client!: HttpClient;

    @Inject
    private exporter!: InMemorySpanExporter;

    @Test
    async theFilterRecordsToTheServerSpanInRequestAndResponseFilters(): Promise<void> {
        Assertions.assertEquals("Hello", await this.client.retrieve("/api/hello"));

        // the server span is finished after the response filters ran, which may happen after the client got the response
        const span = await awaitSpan(this.exporter, s => s.getKind() === SpanKind.SERVER);
        Assertions.assertEquals("GET /api/hello", span.getName());
        Assertions.assertEquals("value", attribute(span, "example.attribute"));
        Assertions.assertEquals("value", attribute(span, "example.response.attribute"));
    }
}
