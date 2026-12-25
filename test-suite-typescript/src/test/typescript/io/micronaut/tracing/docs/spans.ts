import { AttributeKey } from "java:io.opentelemetry.api.common";
import { InMemorySpanExporter } from "java:io.opentelemetry.sdk.testing.exporter";
import { SpanData } from "java:io.opentelemetry.sdk.trace.data";

/** The value of a text attribute of a span. */
export function attribute(span: SpanData, name: string): string | null {
    return span.getAttributes().get(AttributeKey.stringKey(name));
}

/** Waits up to ten seconds for a finished span. */
export async function awaitSpan(exporter: InMemorySpanExporter, matches: (span: SpanData) => boolean): Promise<SpanData> {
    const deadline = Date.now() + 10_000;
    while (Date.now() < deadline) {
        for (const span of exporter.getFinishedSpanItems()) {
            if (matches(span)) {
                return span;
            }
        }
        await new Promise(resolve => setTimeout(resolve, 20));
    }
    throw new Error("The span did not finish");
}
