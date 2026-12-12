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

import io.micronaut.context.BeanContext;
import io.micronaut.context.BeanResolutionTracer;
import io.micronaut.context.DisabledBean;
import io.micronaut.context.env.Environment;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.core.util.StringUtils;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.BeanDefinitionReference;
import io.micronaut.tracing.opentelemetry.conf.OpenTelemetryConfigurationProperties;
import org.jspecify.annotations.Nullable;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A {@link BeanResolutionTracer} that records the creation of the beans while the application context starts.
 *
 * <p>The tracer is created before any bean exists, the {@code OpenTelemetry} bean included, so it only records
 * the timings. {@link StartupTraceEmitter} turns them into spans of a {@code micronaut.startup} trace on the
 * {@code StartupEvent}, with the recorded timestamps. Beans created after that are not recorded. When
 * OpenTelemetry is disabled ({@code micronaut.otel.enabled=false}) nothing is recorded, as nothing would be
 * emitted.</p>
 *
 * <p>The callbacks of the tracer run on the resolving thread and nest strictly per thread, so the bean that a
 * bean is created for is the innermost bean in creation on the same thread.</p>
 *
 * @author Graeme Rocher
 * @since 8.4.0
 */
@Internal
public final class StartupTraceRecorder implements BeanResolutionTracer {

    /**
     * Bounds the recorded creations: the others are counted, not recorded.
     */
    static final int MAX_CREATIONS = 10_000;

    private static final String OTEL_ENABLED = OpenTelemetryConfigurationProperties.PREFIX + ".enabled";

    /**
     * The recorders by context. A recorder must not reference its context, the key of this weak map, so that a
     * context whose start failed, and that is never shut down, can still be collected.
     */
    private static final Map<BeanContext, StartupTraceRecorder> RECORDERS = Collections.synchronizedMap(new WeakHashMap<>());

    private final long startEpochNanos;
    private final long startNanoTime;
    // guarded by itself, as are finished and dropped
    private final List<Creation> creations = new ArrayList<>();
    private final ThreadLocal<Deque<Creation>> inCreation = ThreadLocal.withInitial(ArrayDeque::new);
    private final ThreadLocal<Deque<InjectionPoint>> injections = ThreadLocal.withInitial(ArrayDeque::new);
    private final AtomicBoolean registered = new AtomicBoolean();
    private volatile boolean finished;
    private int dropped;

    StartupTraceRecorder() {
        Instant now = Instant.now();
        this.startEpochNanos = TimeUnit.SECONDS.toNanos(now.getEpochSecond()) + now.getNano();
        this.startNanoTime = System.nanoTime();
    }

    /**
     * @param beanContext the bean context
     * @return whether a recorder records the startup of the given context
     */
    static boolean isRecording(BeanContext beanContext) {
        return RECORDERS.containsKey(beanContext);
    }

    /**
     * Removes the recorder of the given context.
     *
     * @param beanContext the bean context
     * @return the recorder that traced the context, {@code null} if none
     */
    static @Nullable StartupTraceRecorder remove(BeanContext beanContext) {
        return RECORDERS.remove(beanContext);
    }

    @Override
    public void traceInitialConfiguration(Environment environment,
                                          Collection<BeanDefinitionReference<Object>> beanReferences,
                                          Collection<DisabledBean<?>> disabledBeans) {
        if (StringUtils.FALSE.equals(environment.getProperty(OTEL_ENABLED, String.class).orElse(null))) {
            // the emitter is disabled with OpenTelemetry: nothing would ever take the recording. The value is
            // compared as the @Requires(notEquals = "false") of the OpenTelemetry package does, so that the
            // recording is discarded exactly when the emitter is disabled
            discard();
        }
    }

    @Override
    public void traceBeanCreation(Resolution resolution, BeanDefinition<?> beanDefinition, Argument<?> beanType) {
        if (finished) {
            return;
        }
        register(resolution.getBeanContext());
        Deque<Creation> stack = inCreation.get();
        Creation parent = stack.peek();
        InjectionPoint injection = injections.get().peek();
        // the injection point the bean is created for, if it is the innermost one of the bean in creation
        if (injection != null && parent != null && injection.depth != stack.size()) {
            injection = null;
        }
        Creation creation = new Creation(beanDefinition.getBeanType(), parent, injection, nanos());
        synchronized (creations) {
            if (finished) {
                return;
            }
            if (creations.size() < MAX_CREATIONS) {
                creations.add(creation);
            } else {
                dropped++;
            }
        }
        stack.push(creation);
    }

    @Override
    public void traceBeanCreated(Resolution resolution, BeanDefinition<?> beanDefinition) {
        if (finished) {
            release();
            return;
        }
        Creation creation = inCreation.get().poll();
        if (creation != null) {
            creation.end(nanos(), null);
        }
    }

    @Override
    public void traceBeanCreationFailed(Resolution resolution, BeanDefinition<?> beanDefinition, Throwable failure) {
        if (finished) {
            release();
            return;
        }
        Creation creation = inCreation.get().poll();
        if (creation != null) {
            creation.end(nanos(), Failure.of(failure));
        }
    }

    @Override
    public void traceInjectBean(Resolution resolution, Injection injection) {
        if (finished) {
            return;
        }
        injections.get().push(new InjectionPoint(
            injection.getKind().name().toLowerCase(Locale.ROOT),
            injection.getDeclaringBean().getBeanType().getName(),
            injection.getMemberName(),
            inCreation.get().size()));
    }

    @Override
    public void traceInjectComplete(Resolution resolution, Injection injection) {
        if (finished) {
            release();
            return;
        }
        injections.get().poll();
    }

    @Override
    public void traceContextShutdown(BeanContext beanContext) {
        discard();
        RECORDERS.remove(beanContext);
    }

    /**
     * Stops recording and takes the recording, frozen at this time: a creation that completes later is still in
     * progress in the recording.
     *
     * @return the recording
     */
    Recording finish() {
        synchronized (creations) {
            finished = true;
            long endNanoTime = nanos();
            List<RecordedCreation> recorded = new ArrayList<>(creations.size());
            for (Creation creation : creations) {
                recorded.add(creation.freeze(endNanoTime));
            }
            Recording recording = new Recording(startEpochNanos, epochNanos(endNanoTime), recorded, dropped);
            creations.clear();
            dropped = 0;
            return recording;
        }
    }

    /**
     * Stops recording and discards what was recorded.
     */
    private void discard() {
        synchronized (creations) {
            finished = true;
            creations.clear();
            dropped = 0;
        }
        release();
    }

    /**
     * Releases the creations and injections that the current thread has in progress, once recording stopped.
     */
    private void release() {
        inCreation.remove();
        injections.remove();
    }

    /**
     * @param nanoTime a {@link System#nanoTime()} value
     * @return the epoch nanos of the given value
     */
    long epochNanos(long nanoTime) {
        return startEpochNanos + (nanoTime - startNanoTime);
    }

    private void register(BeanContext context) {
        if (!registered.get() && registered.compareAndSet(false, true)) {
            StartupTraceRecorder existing = RECORDERS.putIfAbsent(context, this);
            if (existing != null && existing != this) {
                // another recorder records this context: this one would never be finished
                discard();
            }
        }
    }

    private static long nanos() {
        return System.nanoTime();
    }

    /**
     * The startup recording.
     *
     * @param startEpochNanos the start of the context, in epoch nanos
     * @param endEpochNanos   the end of the recording, in epoch nanos
     * @param creations       the recorded creations, in creation order
     * @param dropped         the number of creations that were not recorded
     */
    record Recording(long startEpochNanos, long endEpochNanos, List<RecordedCreation> creations, int dropped) {
    }

    /**
     * A creation as it was when the recording was taken.
     *
     * @param creation    the creation
     * @param endNanoTime the {@link System#nanoTime()} at which it completed, {@code 0} if it was still in progress
     * @param failure     the failure of the creation, if it failed by then
     */
    record RecordedCreation(Creation creation, long endNanoTime, @Nullable Failure failure) {

        /**
         * @return whether the creation completed before the recording was taken
         */
        boolean ended() {
            return endNanoTime != 0;
        }
    }

    /**
     * The failure of a creation, detached from the exception: an exception of the context may reference the
     * context, through its bean definitions, and must not be retained.
     *
     * @param type       the class name of the exception
     * @param message    the message of the exception
     * @param stackTrace the stack trace of the exception
     */
    record Failure(String type, @Nullable String message, String stackTrace) {

        static Failure of(Throwable failure) {
            StringWriter stackTrace = new StringWriter();
            try (PrintWriter writer = new PrintWriter(stackTrace)) {
                failure.printStackTrace(writer);
            }
            return new Failure(failure.getClass().getName(), failure.getMessage(), stackTrace.toString());
        }
    }

    /**
     * An injection point.
     *
     * @param kind          the kind, e.g. {@code constructor}
     * @param declaringType the bean type declaring the injection point
     * @param member        the member name
     * @param depth         the number of beans in creation when it was resolved
     */
    record InjectionPoint(String kind, String declaringType, String member, int depth) {
    }

    /**
     * The creation of a bean.
     */
    static final class Creation {

        final Class<?> beanType;
        final @Nullable Creation parent;
        final @Nullable InjectionPoint injection;
        final long startNanoTime;
        volatile long endNanoTime;
        // written before the volatile end time and read after it (see freeze): the end time publishes it
        private @Nullable Failure failure;

        Creation(Class<?> beanType, @Nullable Creation parent, @Nullable InjectionPoint injection, long startNanoTime) {
            this.beanType = beanType;
            this.parent = parent;
            this.injection = injection;
            this.startNanoTime = startNanoTime;
        }

        void end(long nanoTime, @Nullable Failure error) {
            // the failure is written first: it is visible to whoever reads the end time
            this.failure = error;
            this.endNanoTime = nanoTime;
        }

        RecordedCreation freeze(long cutoffNanoTime) {
            long end = endNanoTime;
            if (end == 0 || end - cutoffNanoTime > 0) {
                // still in progress at the cutoff: a later completion, or failure, is not part of the recording
                return new RecordedCreation(this, 0, null);
            }
            return new RecordedCreation(this, end, failure);
        }
    }
}
