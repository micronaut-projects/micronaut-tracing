// tag::imports[]
import { TraceInspector, TraceQuery, TraceSummary } from "java:io.micronaut.tracing.opentelemetry.inspector";
import { Singleton } from "java:jakarta.inject";
import { Duration } from "java:java.time";
import { List } from "java:java.util";
// end::imports[]

// tag::clazz[]
@Singleton
export class SlowErrorTraces {

    constructor(private readonly traceInspector: TraceInspector) { // <1>
    }

    find(): List<TraceSummary> {
        return this.traceInspector.traces(TraceQuery.builder() // <2>
            .errorsOnly(true)
            .minDuration(Duration.ofMillis(500))
            .limit(10)
            .build());
    }
}
// end::clazz[]
