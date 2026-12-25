// tag::imports[]
import { Ordered } from "java:io.micronaut.core.order";
import { HttpRequest, MutableHttpResponse } from "java:io.micronaut.http";
import { RequestFilter, ResponseFilter, ServerFilter } from "java:io.micronaut.http.annotation";
import { ServerFilterPhase } from "java:io.micronaut.http.filter";
import { Span } from "java:io.opentelemetry.api.trace";
import type { int } from "micronaut";
// end::imports[]

// tag::filter[]
@ServerFilter("/api/**")
export class OrderedTracingServerFilter implements Ordered {

    @RequestFilter
    traceRequest(request: HttpRequest<any>): void {
        Span.current().setAttribute("example.attribute", "value"); // <1>
    }

    @ResponseFilter
    traceResponse(request: HttpRequest<any>, response: MutableHttpResponse<any>): void {
        Span.current().setAttribute("example.response.attribute", "value"); // <2>
    }

    getOrder(): int {
        return ServerFilterPhase.TRACING.after(); // <3>
    }
}
// end::filter[]
