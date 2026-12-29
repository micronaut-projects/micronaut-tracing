import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { ResourceProvider } from "java:io.micronaut.tracing.opentelemetry";
import { Ec2Resource } from "java:io.opentelemetry.contrib.aws.resource";
import { Resource } from "java:io.opentelemetry.sdk.resources";
import { Singleton } from "java:jakarta.inject";
// end::imports[]

@Requires({ property: "spec.name", value: "AwsResourceProviderTest" })
// tag::clazz[]
@Singleton
export class AwsResourceProvider implements ResourceProvider {

    resource(): Resource {
        return Resource.getDefault()
            .merge(Ec2Resource.get());
    }
}
// end::clazz[]
