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

import brave.opentracing.BraveTracer;
import brave.propagation.CurrentTraceContext;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.reflect.ClassUtils;
import io.opentracing.Scope;
import io.opentracing.Tracer;

/**
 * Clears the scope of the Brave OpenTracing tracer, whose {@code activateSpan(null)} leaves the active span active
 * and returns {@code null}. Only loaded when {@code brave-opentracing} is on the classpath.
 *
 * @author Graeme Rocher
 * @since 8.4.0
 */
@Internal
final class BraveScopes {

    private static final boolean PRESENT =
        ClassUtils.isPresent("brave.opentracing.BraveTracer", BraveScopes.class.getClassLoader());

    private BraveScopes() {
    }

    /**
     * @param tracer the tracer
     * @return a scope with no active span that restores the previous scope when closed, or {@code null} if the
     *     tracer is not the Brave tracer
     */
    static @Nullable Scope clear(Tracer tracer) {
        return PRESENT ? Brave.clear(tracer) : null;
    }

    /**
     * The code that uses the Brave classes, loaded only when they are present.
     */
    private static final class Brave {

        private Brave() {
        }

        // the scope is returned open on purpose: the propagated context element closes it when it restores the
        // thread context
        @SuppressWarnings("java:S2095")
        static @Nullable Scope clear(Tracer tracer) {
            if (!(tracer instanceof BraveTracer braveTracer)) {
                return null;
            }
            CurrentTraceContext.Scope scope = braveTracer.unwrap().currentTraceContext().newScope(null);
            return scope::close;
        }
    }
}
