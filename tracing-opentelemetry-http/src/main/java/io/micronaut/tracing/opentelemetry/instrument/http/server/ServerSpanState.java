/*
 * Copyright 2017-2022 original authors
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
package io.micronaut.tracing.opentelemetry.instrument.http.server;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.core.propagation.PropagatedContextElement;
import io.micronaut.http.HttpRequest;
import io.opentelemetry.context.Context;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The server span of a request. It is stored in a request attribute and in the propagated context, so that it is
 * still found when a request filter replaced the request, and it is ended once, whichever of the response,
 * the error and the cancellation of the request comes first.
 *
 * @param context The context of the server span
 * @param ended   Whether the server span has been ended
 */
@Internal
record ServerSpanState(Context context, AtomicBoolean ended) implements PropagatedContextElement {

    static final String ATTRIBUTE = ServerSpanState.class.getName();

    ServerSpanState(Context context) {
        this(context, new AtomicBoolean());
    }

    /**
     * @return {@code true} if the caller has to end the server span, {@code false} if it was already ended
     */
    boolean tryEnd() {
        return ended.compareAndSet(false, true);
    }

    /**
     * @return Whether the server span has been ended
     */
    boolean isEnded() {
        return ended.get();
    }

    /**
     * Finds the server span of a request.
     *
     * @param request           The request, possibly a replacement of the request the span was started for
     * @param propagatedContext The propagated context of the request
     * @return The server span, or {@code null}
     */
    @Nullable
    static ServerSpanState find(HttpRequest<?> request, @Nullable PropagatedContext propagatedContext) {
        return request.getAttribute(ATTRIBUTE, ServerSpanState.class)
            .or(() -> propagatedContext == null ? Optional.empty() : propagatedContext.find(ServerSpanState.class))
            .orElse(null);
    }
}
