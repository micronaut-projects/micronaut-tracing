package io.micronaut.tracing.docs

import com.sun.net.httpserver.HttpServer
import io.micronaut.context.annotation.Property
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.micronaut.test.support.TestPropertyProvider
import io.micronaut.tracing.opentelemetry.ResourceProvider
import io.opentelemetry.api.common.AttributeKey.stringKey
import org.junit.jupiter.api.Assertions.{assertEquals, assertInstanceOf}
import org.junit.jupiter.api.{AfterAll, Test, TestInstance}

import java.net.{InetAddress, InetSocketAddress}

@Property(name = "spec.name", value = "AwsResourceProviderTest")
@MicronautTest(startApplication = false)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AwsResourceProviderTest extends TestPropertyProvider:

  private val EndpointProperty = "otel.aws.imds.endpointOverride"

  /** Stands in for the metadata service of an EC2 instance. */
  private val metadataService = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress, 0), 0)

  // the EC2 resource is read once, when its class is loaded, so the endpoint has to be set before the context starts
  override def getProperties: java.util.Map[String, String] =
    respond("/latest/api/token", "token")
    respond("/latest/meta-data/hostname", "scala-host")
    respond("/latest/dynamic/instance-identity/document", """{"instanceId":"i-scala","region":"eu-west-1"}""")
    metadataService.start()
    System.setProperty(EndpointProperty, s"localhost:${metadataService.getAddress.getPort}")
    java.util.Map.of()

  @AfterAll
  def stopMetadataService(): Unit =
    System.clearProperty(EndpointProperty)
    metadataService.stop(0)

  @Test
  def theResourceProviderMergesTheAwsResourceIntoTheDefaultResource(resourceProvider: ResourceProvider): Unit =
    assertInstanceOf(classOf[AwsResourceProvider], resourceProvider)

    val resource = resourceProvider.resource()

    assertEquals("opentelemetry", resource.getAttribute(stringKey("telemetry.sdk.name")))
    assertEquals("i-scala", resource.getAttribute(stringKey("host.id")))
    assertEquals("scala-host", resource.getAttribute(stringKey("host.name")))

  private def respond(path: String, body: String): Unit =
    metadataService.createContext(path, exchange =>
      val bytes = body.getBytes
      exchange.sendResponseHeaders(200, bytes.length)
      exchange.getResponseBody.write(bytes)
      exchange.close()
    )
