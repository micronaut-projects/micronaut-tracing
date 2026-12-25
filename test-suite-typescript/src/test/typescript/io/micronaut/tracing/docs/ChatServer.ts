import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { WebSocketSession } from "java:io.micronaut.websocket";
import { OnClose, OnMessage, OnOpen, ServerWebSocket } from "java:io.micronaut.websocket.annotation";
// end::imports[]

@Requires({ property: "spec.name", value: "ChatServerTest" })
// tag::clazz[]
@ServerWebSocket("/chat/{topic}")
export class ChatServer {

    @OnOpen
    onOpen(topic: string, session: WebSocketSession): void { // <1>
        session.sendSync(`Joined ${topic}`);
    }

    @OnMessage
    onMessage(topic: string, message: string, session: WebSocketSession): void { // <2>
        session.sendSync(`[${topic}] ${message}`);
    }

    @OnClose
    onClose(topic: string, session: WebSocketSession): void { // <3>
        // the session is closed: there is nothing left to send
    }
}
// end::clazz[]
