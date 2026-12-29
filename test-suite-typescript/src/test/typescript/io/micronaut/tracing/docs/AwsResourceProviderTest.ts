import { Property } from "java:io.micronaut.context.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { ResourceProvider } from "java:io.micronaut.tracing.opentelemetry";
import { AttributeKey } from "java:io.opentelemetry.api.common";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { AwsResourceProvider } from "./AwsResourceProvider";

@Property({ name: "spec.name", value: "AwsResourceProviderTest" })
@MicronautTest({ startApplication: false })
export class AwsResourceProviderTest {

    @Inject
    private resourceProvider!: ResourceProvider;

    @Test
    theResourceProviderMergesTheAwsResourceIntoTheDefaultResource(): void {
        Assertions.assertTrue(this.resourceProvider instanceof AwsResourceProvider);

        const resource = this.resourceProvider.resource();

        // the default resource attributes are kept when no EC2 metadata endpoint is reachable
        Assertions.assertEquals("opentelemetry", resource.getAttribute(AttributeKey.stringKey("telemetry.sdk.name")));
        Assertions.assertEquals("java", resource.getAttribute(AttributeKey.stringKey("telemetry.sdk.language")));
    }
}
