import { Property, Requires } from "java:io.micronaut.context.annotation";
import { Client } from "java:io.micronaut.http.client.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { WebSocketClient } from "java:io.micronaut.websocket";
import { ClientWebSocket, OnMessage } from "java:io.micronaut.websocket.annotation";
import { SpanKind } from "java:io.opentelemetry.api.trace";
import { InMemorySpanExporter } from "java:io.opentelemetry.sdk.testing.exporter";
import { SpanData } from "java:io.opentelemetry.sdk.trace.data";
import { Inject } from "java:jakarta.inject";
import { AutoCloseable } from "java:java.lang";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { attribute, awaitSpan } from "./spans";

@Requires({ property: "spec.name", value: "ChatServerTest" })
@ClientWebSocket
export abstract class ChatClient implements AutoCloseable {

    @OnMessage
    onMessage(message: string): void {
    }

    abstract send(message: string): Promise<string>;

    abstract close(): void;
}

@Property({ name: "spec.name", value: "ChatServerTest" })
@MicronautTest
export class ChatServerTest {

    @Inject
    @Client("/")
    private webSocketClient!: WebSocketClient;

    @Inject
    private exporter!: InMemorySpanExporter;

    @Test
    async theHandlersOfTheServerAreTraced(): Promise<void> {
        let client: ChatClient | undefined;
        for await (const connected of this.webSocketClient.connect(ChatClient, "/chat/news")) {
            client = connected;
        }
        let message: SpanData;
        try {
            await client!.send("hello");
            message = await this.serverSpan("MESSAGE /chat/{topic}");
        } finally {
            client!.close();
        }

        const open = await this.serverSpan("OPEN /chat/{topic}");
        const close = await this.serverSpan("CLOSE /chat/{topic}");
        const upgrade = await awaitSpan(this.exporter, span => span.getKind() === SpanKind.SERVER);

        // the span of @OnOpen is a child of the span of the HTTP upgrade request
        Assertions.assertEquals(SpanKind.INTERNAL, open.getKind());
        Assertions.assertEquals(upgrade.getSpanId(), open.getParentSpanId());
        Assertions.assertEquals("open", attribute(open, "micronaut.websocket.event"));

        // the spans of @OnMessage and @OnClose start new traces, linked to the upgrade request
        Assertions.assertFalse(message.getParentSpanContext().isValid());
        Assertions.assertEquals(upgrade.getSpanId(), message.getLinks().get(0).getSpanContext().getSpanId());
        Assertions.assertEquals("message", attribute(message, "micronaut.websocket.event"));
        Assertions.assertFalse(close.getParentSpanContext().isValid());
        Assertions.assertEquals(upgrade.getSpanId(), close.getLinks().get(0).getSpanContext().getSpanId());
        Assertions.assertEquals("close", attribute(close, "micronaut.websocket.event"));
    }

    private serverSpan(name: string): Promise<SpanData> {
        return awaitSpan(this.exporter, span => span.getName() === name
            && String(attribute(span, "code.function.name")).startsWith("io.micronaut.tracing.docs.ChatServer."));
    }
}
