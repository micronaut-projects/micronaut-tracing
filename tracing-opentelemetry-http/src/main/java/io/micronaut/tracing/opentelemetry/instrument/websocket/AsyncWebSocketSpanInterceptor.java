/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.tracing.opentelemetry.instrument.websocket;

import io.micronaut.aop.InterceptPhase;
import io.micronaut.aop.InterceptorBean;
import io.micronaut.aop.MethodInterceptor;
import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.util.StringUtils;
import io.micronaut.tracing.opentelemetry.annotation.WebSocketSpan;
import io.micronaut.websocket.WebSocketSession;
import io.opentelemetry.api.OpenTelemetry;
import jakarta.inject.Singleton;

/**
 * Ends the span of a dispatched {@code @Async} WebSocket handler on the thread that runs it: ordered after the
 * {@code AsyncInterceptor}, while {@link WebSocketSpanInterceptor} starts the span before the dispatch.
 *
 * @author Graeme Rocher
 * @since 8.4.0
 */
@Internal
@Singleton
// the requirements of WebSocketSpanInterceptor: a disabled definition would still satisfy @Requires(beans = ...)
@Requires(beans = OpenTelemetry.class)
@Requires(classes = WebSocketSession.class)
@Requires(bean = OpenTelemetryWebSocketConfig.class, beanProperty = "enabled", value = StringUtils.TRUE)
@InterceptorBean(WebSocketSpan.class)
final class AsyncWebSocketSpanInterceptor implements MethodInterceptor<Object, Object> {

    private final WebSocketSpanInterceptor webSocketSpanInterceptor;

    /**
     * @param webSocketSpanInterceptor the interceptor that starts the spans
     */
    AsyncWebSocketSpanInterceptor(WebSocketSpanInterceptor webSocketSpanInterceptor) {
        this.webSocketSpanInterceptor = webSocketSpanInterceptor;
    }

    @Override
    public int getOrder() {
        // inside of the AsyncInterceptor: on the thread that runs the handler
        return InterceptPhase.ASYNC.getPosition() + 1;
    }

    @Override
    public @Nullable Object intercept(MethodInvocationContext<Object, Object> context) {
        return webSocketSpanInterceptor.interceptDispatched(context);
    }
}
