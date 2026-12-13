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
import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.core.util.StringUtils;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.scheduling.ScheduledExecution;
import io.micronaut.scheduling.annotation.Async;
import io.micronaut.scheduling.annotation.Scheduled;
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext;
import io.micronaut.tracing.opentelemetry.annotation.ScheduledSpan;
import io.micronaut.tracing.util.TracedMethod;
import io.micronaut.tracing.util.TracedMethodCache;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.AttributesBuilder;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.ContextKey;
import io.opentelemetry.instrumentation.api.incubator.semconv.code.CodeSpanNameExtractor;
import io.opentelemetry.instrumentation.api.instrumenter.AttributesExtractor;
import io.opentelemetry.instrumentation.api.instrumenter.Instrumenter;
import io.opentelemetry.instrumentation.api.instrumenter.SpanKindExtractor;
import io.opentelemetry.instrumentation.api.instrumenter.SpanNameExtractor;
import io.opentelemetry.instrumentation.api.incubator.semconv.util.ClassAndMethod;
import io.opentelemetry.semconv.CodeAttributes;
import jakarta.inject.Singleton;

import java.util.Arrays;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Traces the runs of the {@code @Scheduled} methods: each invocation of a method by the scheduler is an
 * {@code INTERNAL} span named after the method ({@code ClassName.method}), the root span of a new trace
 * whatever the context of the scheduler thread. The span has the {@code code.function.name} attribute and the
 * schedule that triggered the run ({@code micronaut.scheduled.cron}, {@code micronaut.scheduled.fixed_delay} or
 * {@code micronaut.scheduled.fixed_rate}), and records the exception of a failed run.
 *
 * <p>The interceptor is bound by {@link ScheduledSpan}, which the {@code micronaut-tracing-opentelemetry-annotation}
 * processor adds to the scheduled methods. A direct call of a scheduled method by the application is not traced:
 * the interceptor only starts a span when the {@link ScheduledExecution} of the current propagated context is the
 * invocation of the intercepted method.</p>
 *
 * <p>The span of the run of an {@code @Async} scheduled method starts before the other tracing interceptors of
 * the method, such as {@code @NewSpan}, so their spans are children of the run, and ends on the thread that runs
 * the method, in {@link AsyncScheduledSpanInterceptor}, which is ordered after the {@code AsyncInterceptor}: the
 * span covers the work of the method, also of a {@code void} method, and not only its dispatch. The run reaches
 * that thread with the invocation, so also on an executor that does not propagate the context, and its span is
 * current while the method runs.</p>
 *
 * <p>Disabled with {@code tracing.opentelemetry.scheduled.enabled=false}.</p>
 *
 * @author Graeme Rocher
 * @since 8.4.0
 */
@Internal
@Singleton
@Requires(beans = OpenTelemetry.class)
// the bound value, so that the interceptor is active exactly when the configuration is enabled, e.g. not for FALSE
@Requires(bean = OpenTelemetryScheduledConfig.class, beanProperty = "enabled", value = StringUtils.TRUE)
@InterceptorBean(ScheduledSpan.class)
public final class ScheduledSpanInterceptor implements MethodInterceptor<Object, Object> {

    /**
     * The {@code micronaut.scheduled.cron} attribute: the cron expression of the schedule.
     */
    public static final AttributeKey<String> CRON = AttributeKey.stringKey("micronaut.scheduled.cron");

    /**
     * The {@code micronaut.scheduled.fixed_delay} attribute: the fixed delay of the schedule.
     */
    public static final AttributeKey<String> FIXED_DELAY = AttributeKey.stringKey("micronaut.scheduled.fixed_delay");

    /**
     * The {@code micronaut.scheduled.fixed_rate} attribute: the fixed rate of the schedule.
     */
    public static final AttributeKey<String> FIXED_RATE = AttributeKey.stringKey("micronaut.scheduled.fixed_rate");

    private static final String INSTRUMENTATION_NAME = "io.micronaut.scheduling";

    /**
     * The scheduled invocation traced by the span of the context, so that a nested invocation of the same
     * method within the run does not start a second span.
     */
    private static final ContextKey<ScheduledExecution> EXECUTION = ContextKey.named("micronaut-scheduled-execution");

    /**
     * The run of an {@code @Async} scheduled method started before its dispatch, ended where the method runs.
     */
    private static final ContextKey<AsyncRun> ASYNC_RUN = ContextKey.named("micronaut-scheduled-async-run");

    /**
     * The attribute of the invocation of an {@code @Async} scheduled method that carries its run to the thread of
     * the executor, which may not propagate the context.
     */
    private static final String ASYNC_RUN_ATTRIBUTE = ScheduledSpanInterceptor.class.getName() + ".asyncRun";

    private static final SpanNameExtractor<ClassAndMethod> NAMES =
        CodeSpanNameExtractor.create(ClassAndMethod.codeAttributesGetter());

    private final Instrumenter<ScheduledRun, Object> instrumenter;
    private final TracedMethodCache<ScheduledMethod> methods = new TracedMethodCache<>(ScheduledSpanInterceptor::resolve);

    /**
     * @param openTelemetry the OpenTelemetry instance
     */
    public ScheduledSpanInterceptor(OpenTelemetry openTelemetry) {
        this.instrumenter = Instrumenter.<ScheduledRun, Object>builder(openTelemetry, INSTRUMENTATION_NAME,
                run -> run.method().spanName())
            .addAttributesExtractor(new ScheduledAttributesExtractor())
            .buildInstrumenter(SpanKindExtractor.alwaysInternal());
    }

    @Override
    public int getOrder() {
        // outside of the other tracing interceptors of the method, such as @NewSpan
        return InterceptPhase.TRACE.getPosition() - 1;
    }

    @Override
    public @Nullable Object intercept(MethodInvocationContext<Object, Object> context) {
        return intercept(context, false);
    }

    /**
     * Traces the run of a scheduled method.
     *
     * @param context    the invocation
     * @param asyncPhase whether the invocation is intercepted after the {@code AsyncInterceptor}, on the thread
     *                   that runs an {@code @Async} method
     * @return the result of the method
     */
    @Nullable Object intercept(MethodInvocationContext<Object, Object> context, boolean asyncPhase) {
        if (asyncPhase) {
            // only the dispatched invocation carries the run, not a nested invocation of the method within it
            AsyncRun asyncRun = context.getAttribute(ASYNC_RUN_ATTRIBUTE, AsyncRun.class).orElse(null);
            return asyncRun == null ? context.proceed() : proceedInAsyncRun(context, asyncRun);
        }
        ScheduledExecution execution = ScheduledExecution.current().orElse(null);
        if (execution == null || !isInvocationOf(execution.method(), context)) {
            return context.proceed();
        }
        if (Context.current().get(EXECUTION) == execution) {
            return context.proceed();
        }
        ScheduledRun run = new ScheduledRun(methods.get(context), execution.schedule());
        // a run is the root of a new trace, whatever the context of the scheduler thread
        Context parentContext = Context.root();
        if (!instrumenter.shouldStart(parentContext, run)) {
            return context.proceed();
        }
        return proceedInRun(context, execution, run, instrumenter.start(parentContext, run));
    }

    /**
     * Invokes a scheduled method in its started run, and ends the run when the method returns, when its stage
     * completes, or, for an {@code @Async} method, where it runs.
     */
    // errors such as AssertionError must end the span too; the throwable is rethrown unchanged.
    // context::proceed is ambiguous: proceed is overloaded and propagate takes a Supplier or a Runnable
    @SuppressWarnings({"java:S1181", "java:S1612"})
    private @Nullable Object proceedInRun(MethodInvocationContext<Object, Object> context,
                                          ScheduledExecution execution,
                                          ScheduledRun run,
                                          Context startedContext) {
        Context spanContext = startedContext.with(EXECUTION, execution);
        AsyncRun asyncRun = null;
        if (run.method().async()) {
            // the span is ended where the method runs, after the AsyncInterceptor dispatched it
            asyncRun = new AsyncRun(run, spanContext);
            spanContext = spanContext.with(ASYNC_RUN, asyncRun);
            context.setAttribute(ASYNC_RUN_ATTRIBUTE, asyncRun);
        }
        Context runContext = spanContext;
        try {
            // the callback form works in both the thread-local and the scoped-value propagation modes
            Object result = PropagatedContext.getOrEmpty()
                .plus(new OpenTelemetryPropagationContext(runContext))
                .propagate(() -> context.proceed());
            if (asyncRun != null) {
                if (result instanceof CompletionStage<?> stage) {
                    // also ends the run when the executor did not propagate it to the thread of the method
                    AsyncRun pending = asyncRun;
                    stage.whenComplete((value, error) -> pending.end(value, unwrap(error)));
                }
            } else if (result instanceof CompletionStage<?> stage) {
                // the run ends when the stage of the method completes, not when it returns
                stage.whenComplete((value, error) -> instrumenter.end(runContext, run, value, unwrap(error)));
            } else {
                instrumenter.end(runContext, run, result, null);
            }
            return result;
        } catch (Throwable e) {
            if (asyncRun != null) {
                asyncRun.end(null, e);
            } else {
                instrumenter.end(runContext, run, null, e);
            }
            throw e;
        }
    }

    /**
     * Runs an {@code @Async} scheduled method on the thread of its executor, in the run started before its
     * dispatch, and ends the run when the method returns, or when its stage completes.
     */
    // errors such as AssertionError must end the span too; the throwable is rethrown unchanged.
    // context::proceed is ambiguous: proceed is overloaded and propagate takes a Supplier or a Runnable
    @SuppressWarnings({"java:S1181", "java:S1612"})
    private @Nullable Object proceedInAsyncRun(MethodInvocationContext<Object, Object> context, AsyncRun asyncRun) {
        if (!asyncRun.claimed.compareAndSet(false, true)) {
            return context.proceed();
        }
        try {
            Object result;
            if (Context.current().get(ASYNC_RUN) == asyncRun) {
                result = context.proceed();
            } else {
                // the executor did not propagate the context: the span of the run is current while the method runs
                result = PropagatedContext.getOrEmpty()
                    .plus(new OpenTelemetryPropagationContext(asyncRun.spanContext.with(ASYNC_RUN, asyncRun)))
                    .propagate(() -> context.proceed());
            }
            if (result instanceof CompletionStage<?> stage) {
                stage.whenComplete((value, error) -> asyncRun.end(value, unwrap(error)));
            } else {
                asyncRun.end(result, null);
            }
            return result;
        } catch (Throwable e) {
            asyncRun.end(null, e);
            throw e;
        }
    }

    private static @Nullable Throwable unwrap(@Nullable Throwable error) {
        return error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
    }

    private static boolean isInvocationOf(ExecutableMethod<?, ?> scheduled, MethodInvocationContext<Object, Object> context) {
        ExecutableMethod<Object, Object> intercepted = context.getExecutableMethod();
        if (scheduled == intercepted) {
            return true;
        }
        return scheduled.getMethodName().equals(intercepted.getMethodName())
            && scheduled.getDeclaringType().isAssignableFrom(intercepted.getDeclaringType())
            && Arrays.equals(scheduled.getArgumentTypes(), intercepted.getArgumentTypes());
    }

    private static ScheduledMethod resolve(MethodInvocationContext<?, ?> context) {
        Class<?> declaringType = context.getDeclaringType();
        String methodName = TracedMethod.methodName(context.getExecutableMethod());
        String spanName = NAMES.extract(ClassAndMethod.create(declaringType, methodName));
        return new ScheduledMethod(spanName, declaringType.getName() + '.' + methodName, context.hasStereotype(Async.class));
    }

    /**
     * The per-method data of the interceptor.
     *
     * @param spanName     the span name
     * @param functionName the fully qualified name of the method, the {@code code.function.name} attribute
     * @param async        whether the method is {@code @Async}, so traced by {@link AsyncScheduledSpanInterceptor}
     */
    record ScheduledMethod(String spanName, String functionName, boolean async) {
    }

    /**
     * The run of an {@code @Async} scheduled method, ended once: on the thread that runs the method, or by the
     * dispatching thread when the dispatch fails or the stage of the method completes.
     */
    private final class AsyncRun {

        private final ScheduledRun run;
        private final AtomicBoolean claimed = new AtomicBoolean();
        private final AtomicBoolean ended = new AtomicBoolean();
        private final Context spanContext;

        AsyncRun(ScheduledRun run, Context spanContext) {
            this.run = run;
            this.spanContext = spanContext;
        }

        void end(@Nullable Object result, @Nullable Throwable error) {
            if (ended.compareAndSet(false, true)) {
                instrumenter.end(spanContext, run, result, error);
            }
        }
    }

    /**
     * A run of a scheduled method, the request of the instrumenter.
     *
     * @param method   the scheduled method
     * @param schedule the schedule that triggered the run
     */
    record ScheduledRun(ScheduledMethod method, AnnotationValue<Scheduled> schedule) {
    }

    /**
     * Adds the code and schedule attributes.
     */
    private static final class ScheduledAttributesExtractor implements AttributesExtractor<ScheduledRun, Object> {

        @Override
        public void onStart(AttributesBuilder attributes, Context parentContext, ScheduledRun run) {
            attributes.put(CodeAttributes.CODE_FUNCTION_NAME, run.method().functionName());
            AnnotationValue<Scheduled> schedule = run.schedule();
            schedule.stringValue("cron").filter(StringUtils::isNotEmpty)
                .ifPresent(cron -> attributes.put(CRON, cron));
            schedule.stringValue("fixedDelay").filter(StringUtils::isNotEmpty)
                .ifPresent(delay -> attributes.put(FIXED_DELAY, delay));
            schedule.stringValue("fixedRate").filter(StringUtils::isNotEmpty)
                .ifPresent(rate -> attributes.put(FIXED_RATE, rate));
        }

        @Override
        public void onEnd(AttributesBuilder attributes,
                          Context context,
                          ScheduledRun run,
                          @Nullable Object response,
                          @Nullable Throwable error) {
            // the attributes are only added on start
        }
    }
}
