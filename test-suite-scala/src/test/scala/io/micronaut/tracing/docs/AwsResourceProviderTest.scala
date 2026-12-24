package io.micronaut.tracing.docs

import io.micronaut.context.annotation.Property
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.micronaut.tracing.opentelemetry.ResourceProvider
import io.opentelemetry.api.common.AttributeKey.stringKey
import org.junit.jupiter.api.Assertions.{assertEquals, assertInstanceOf}
import org.junit.jupiter.api.Test

@Property(name = "spec.name", value = "AwsResourceProviderTest")
@MicronautTest(startApplication = false)
class AwsResourceProviderTest(resourceProvider: ResourceProvider):

  @Test
  def theResourceProviderMergesTheAwsResourceIntoTheDefaultResource(): Unit =
    assertInstanceOf(classOf[AwsResourceProvider], resourceProvider)

    val resource = resourceProvider.resource()

    // the default resource attributes are kept when no EC2 metadata endpoint is reachable
    assertEquals("opentelemetry", resource.getAttribute(stringKey("telemetry.sdk.name")))
    assertEquals("java", resource.getAttribute(stringKey("telemetry.sdk.language")))
