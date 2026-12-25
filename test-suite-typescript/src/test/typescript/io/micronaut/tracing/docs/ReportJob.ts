import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { Scheduled } from "java:io.micronaut.scheduling.annotation";
import { Singleton } from "java:jakarta.inject";
// end::imports[]

@Requires({ property: "spec.name", value: "ReportJobTest" })
// tag::clazz[]
@Singleton
export class ReportJob {

    @Scheduled({ fixedDelay: "5m" })
    generate(): void { // <1>
        // generate the report
    }
}
// end::clazz[]
