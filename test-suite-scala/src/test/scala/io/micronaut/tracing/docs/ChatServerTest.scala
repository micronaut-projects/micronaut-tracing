package io.micronaut.tracing.docs

import io.micronaut.context.annotation.{Property, Requires}
import io.micronaut.http.client.annotation.Client
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.micronaut.websocket.WebSocketClient
import io.micronaut.websocket.annotation.{ClientWebSocket, OnMessage}
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.data.SpanData
import org.junit.jupiter.api.Assertions.{assertEquals, assertFalse}
import org.junit.jupiter.api.Test
import reactor.core.publisher.Mono

@Property(name = "spec.name", value = "ChatServerTest")
@MicronautTest
class ChatServerTest(@Client("/") webSocketClient: WebSocketClient, exporter: InMemorySpanExporter):

  private val event = stringKey("micronaut.websocket.event")
  private val function = stringKey("code.function.name")

  @Test
  def theHandlersOfTheServerAreTraced(): Unit =
    val client = Mono.from(webSocketClient.connect(classOf[ChatClient], "/chat/news")).block()
    client.send("hello")
    val message = awaitServerSpan("MESSAGE /chat/{topic}")
    client.close()

    val open = awaitServerSpan("OPEN /chat/{topic}")
    val close = awaitServerSpan("CLOSE /chat/{topic}")
    val upgrade = exporter.awaitSpan("server span")(_.getKind == SpanKind.SERVER)

    // the span of @OnOpen is a child of the span of the HTTP upgrade request
    assertEquals(SpanKind.INTERNAL, open.getKind)
    assertEquals(upgrade.getSpanId, open.getParentSpanId)
    assertEquals("open", open.getAttributes.get(event))

    // the spans of @OnMessage and @OnClose start new traces, linked to the upgrade request
    assertFalse(message.getParentSpanContext.isValid)
    assertEquals(upgrade.getSpanId, message.getLinks.get(0).getSpanContext.getSpanId)
    assertEquals("message", message.getAttributes.get(event))
    assertFalse(close.getParentSpanContext.isValid)
    assertEquals(upgrade.getSpanId, close.getLinks.get(0).getSpanContext.getSpanId)
    assertEquals("close", close.getAttributes.get(event))

  // the handlers of the client are traced too, so this only looks at those of the server
  private def awaitServerSpan(name: String): SpanData =
    val prefix = classOf[ChatServer].getName + "."
    exporter.awaitSpan(s"span named $name") { span =>
      span.getName == name && Option(span.getAttributes.get(function)).exists(_.startsWith(prefix))
    }

@Requires(property = "spec.name", value = "ChatServerTest")
@ClientWebSocket
abstract class ChatClient extends AutoCloseable:

  @OnMessage
  def onMessage(message: String): Unit = ()

  def send(message: String): Unit
