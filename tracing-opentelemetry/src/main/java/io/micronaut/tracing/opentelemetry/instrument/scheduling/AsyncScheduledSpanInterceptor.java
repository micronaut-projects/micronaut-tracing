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
package io.micronaut.tracing.opentelemetry.instrument.scheduling;

import io.micronaut.aop.InterceptPhase;
import io.micronaut.aop.InterceptorBean;
import io.micronaut.aop.MethodInterceptor;
import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.util.StringUtils;
import io.micronaut.tracing.opentelemetry.annotation.ScheduledSpan;
import io.opentelemetry.api.OpenTelemetry;
import jakarta.inject.Singleton;

/**
 * Traces the runs of the {@code @Async} scheduled methods on the thread that runs them: ordered after the
 * {@code AsyncInterceptor}, so the span covers the work of the method until it returns, or until its stage
 * completes, rather than its dispatch. See {@link ScheduledSpanInterceptor}.
 *
 * @since 8.4.0
 */
@Internal
@Singleton
// the requirements of ScheduledSpanInterceptor: a disabled definition would still satisfy @Requires(beans = ...)
@Requires(beans = OpenTelemetry.class)
@Requires(bean = OpenTelemetryScheduledConfig.class, beanProperty = "enabled", value = StringUtils.TRUE)
@InterceptorBean(ScheduledSpan.class)
final class AsyncScheduledSpanInterceptor implements MethodInterceptor<Object, Object> {

    private final ScheduledSpanInterceptor scheduledSpanInterceptor;

    /**
     * @param scheduledSpanInterceptor the interceptor that traces the runs
     */
    AsyncScheduledSpanInterceptor(ScheduledSpanInterceptor scheduledSpanInterceptor) {
        this.scheduledSpanInterceptor = scheduledSpanInterceptor;
    }

    @Override
    public int getOrder() {
        // inside of the AsyncInterceptor: on the thread that runs the method
        return InterceptPhase.ASYNC.getPosition() + 1;
    }

    @Override
    public @Nullable Object intercept(MethodInvocationContext<Object, Object> context) {
        return scheduledSpanInterceptor.intercept(context, true);
    }
}
