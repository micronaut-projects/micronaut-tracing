/*
 * Copyright 2017-2023 original authors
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
package io.micronaut.tracing.opentracing;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.NonNull;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.core.propagation.ThreadPropagatedContextElement;
import io.opentracing.Scope;
import io.opentracing.Span;
import io.opentracing.Tracer;

import java.util.List;

/**
 * The open tracing propagated context.
 *
 * @param tracer The tracer
 * @param span   The span, or {@code null} for no active span (since 8.4.0)
 * @author Denis Stepanov
 * @deprecated OpenTracing is archived. Use Micronaut Tracing OpenTelemetry instead. See the
 * "Migrating from OpenTracing" section of the user guide.
 */
@Deprecated(since = "8.4.0", forRemoval = true)
@Internal
public record OpenTracingPropagationContext(Tracer tracer,
                                            @Nullable Span span) implements ThreadPropagatedContextElement<Scope> {

    /**
     * Creates a propagated context with the current OpenTracing span.
     *
     * @param context The propagated context
     * @param tracer  The tracer
     * @param span    The span, or {@code null} for no active span (since 8.4.0)
     * @return A propagated context with a single OpenTracing context element
     */
    @NonNull
    public static PropagatedContext withSpan(@NonNull PropagatedContext context,
                                             @NonNull Tracer tracer,
                                             @Nullable Span span) {
        OpenTracingPropagationContext element = new OpenTracingPropagationContext(tracer, span);
        PropagatedContext newContext = context;
        List<OpenTracingPropagationContext> existingContexts = context.findAll(OpenTracingPropagationContext.class).toList();
        for (OpenTracingPropagationContext existingContext : existingContexts) {
            newContext = newContext.minus(existingContext);
        }
        return newContext.plus(element);
    }

    @Override
    public Scope updateThreadContext() {
        if (span == null) {
            // Brave's activateSpan(null) leaves the active span active
            Scope cleared = BraveScopes.clear(tracer);
            if (cleared != null) {
                return cleared;
            }
        }
        Scope scope = tracer.activateSpan(span);
        // a tracer may return no scope, for no span
        return scope != null ? scope : NoopScope.INSTANCE;
    }

    /**
     * The scope of a tracer that activated nothing.
     */
    private enum NoopScope implements Scope {
        INSTANCE;

        @Override
        public void close() {
            // nothing was activated
        }
    }

    @Override
    public void restoreThreadContext(Scope oldScope) {
        oldScope.close();
    }
}
