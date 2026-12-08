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
package io.micronaut.tracing.opentelemetry.startup;

import io.micronaut.context.ApplicationContext;
import io.micronaut.context.BeanContext;
import io.micronaut.context.condition.Condition;
import io.micronaut.context.condition.ConditionContext;
import io.micronaut.core.annotation.Internal;

import java.util.Set;

/**
 * Only creates {@link StartupTraceEmitter} when a {@link StartupTraceRecorder} records the startup of the bean
 * context, so that a context without startup tracing has no listener.
 *
 * <p>The recorder only knows its context once the first bean is created, while the condition can be evaluated, and
 * its outcome kept, before that: when an {@code ApplicationContextConfigurer} looks the event listeners up, for
 * example. The condition therefore applies the activation rule of {@link StartupTraceProvider} to the context,
 * and also matches a recorder registered with the context builder.</p>
 *
 * @author Graeme Rocher
 * @since 8.4.0
 */
@Internal
public final class StartupTraceCondition implements Condition {

    @Override
    public boolean matches(ConditionContext context) {
        BeanContext beanContext = context.getBeanContext();
        if (StartupTraceRecorder.isRecording(beanContext)) {
            return true;
        }
        Set<String> environmentNames = beanContext instanceof ApplicationContext applicationContext
            ? applicationContext.getEnvironment().getActiveNames()
            : Set.of();
        return StartupTraceProvider.activates(
            environmentNames,
            beanContext.getContextConfiguration().isBeanResolutionTracerDiscoveryEnabled()
        );
    }
}
