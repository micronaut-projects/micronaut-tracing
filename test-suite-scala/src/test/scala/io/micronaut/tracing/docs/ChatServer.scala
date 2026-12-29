package io.micronaut.tracing.docs

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.websocket.WebSocketSession
import io.micronaut.websocket.annotation.{OnClose, OnMessage, OnOpen, ServerWebSocket}
// end::imports[]

@Requires(property = "spec.name", value = "ChatServerTest")
// tag::clazz[]
@ServerWebSocket("/chat/{topic}")
class ChatServer:

  @OnOpen
  def onOpen(topic: String, session: WebSocketSession): Unit = // <1>
    session.sendSync(s"Joined $topic")

  @OnMessage
  def onMessage(topic: String, message: String, session: WebSocketSession): Unit = // <2>
    session.sendSync(s"[$topic] $message")

  @OnClose
  def onClose(topic: String, session: WebSocketSession): Unit = // <3>
    // the session is closed: there is nothing left to send
    ()
// end::clazz[]
