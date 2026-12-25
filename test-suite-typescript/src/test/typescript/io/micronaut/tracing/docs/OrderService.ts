// tag::imports[]
import { AddingSpanAttributes, SpanAttribute } from "java:io.opentelemetry.instrumentation.annotations";
import { Singleton } from "java:jakarta.inject";
// end::imports[]

// tag::clazz[]
@Singleton
export class OrderService {

    @AddingSpanAttributes // <1>
    process(@SpanAttribute("order.id") orderId: string): string { // <2>
        return `processed ${orderId}`;
    }
}
// end::clazz[]
