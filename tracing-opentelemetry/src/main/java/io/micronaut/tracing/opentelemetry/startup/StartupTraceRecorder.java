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
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.inject.BeanDefinition;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.TimeUnit;

/**
 * A {@link BeanResolutionTracer} that records the creation of the beans while the application context starts.
 *
 * <p>The tracer is created before any bean exists, the {@code OpenTelemetry} bean included, so it only records
 * the timings. {@link StartupTraceEmitter} turns them into spans of a {@code micronaut.startup} trace on the
 * {@code StartupEvent}, with the recorded timestamps. Beans created after that are not recorded.</p>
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

    private static final Map<BeanContext, StartupTraceRecorder> RECORDERS = Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile boolean created;

    private final long startEpochNanos;
    private final long startNanoTime;
    private final List<Creation> creations = new ArrayList<>();
    private final ThreadLocal<Deque<Creation>> inCreation = ThreadLocal.withInitial(ArrayDeque::new);
    private final ThreadLocal<Deque<InjectionPoint>> injections = ThreadLocal.withInitial(ArrayDeque::new);
    private volatile boolean finished;
    private volatile @Nullable BeanContext beanContext;
    private int dropped;

    StartupTraceRecorder() {
        Instant now = Instant.now();
        this.startEpochNanos = TimeUnit.SECONDS.toNanos(now.getEpochSecond()) + now.getNano();
        this.startNanoTime = System.nanoTime();
        created = true;
    }

    /**
     * @return whether a recorder was created in this JVM, i.e. whether startup tracing may be active
     */
    static boolean anyCreated() {
        return created;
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
    public void traceBeanCreation(Resolution resolution, BeanDefinition<?> beanDefinition, Argument<?> beanType) {
        register(resolution.getBeanContext());
        Deque<Creation> stack = inCreation.get();
        Creation parent = stack.peek();
        InjectionPoint injection = injections.get().peek();
        // the injection point the bean is created for, if it is the innermost one of the bean in creation
        if (injection != null && parent != null && injection.depth != stack.size()) {
            injection = null;
        }
        Creation creation = new Creation(beanDefinition.getBeanType(), parent, injection, nanos());
        stack.push(creation);
        if (!finished) {
            synchronized (creations) {
                if (creations.size() < MAX_CREATIONS) {
                    creations.add(creation);
                } else {
                    dropped++;
                }
            }
        }
    }

    @Override
    public void traceBeanCreated(Resolution resolution, BeanDefinition<?> beanDefinition) {
        Creation creation = inCreation.get().poll();
        if (creation != null) {
            creation.end(nanos(), null);
        }
    }

    @Override
    public void traceBeanCreationFailed(Resolution resolution, BeanDefinition<?> beanDefinition, Throwable failure) {
        Creation creation = inCreation.get().poll();
        if (creation != null) {
            creation.end(nanos(), failure);
        }
    }

    @Override
    public void traceInjectBean(Resolution resolution, Injection injection) {
        injections.get().push(new InjectionPoint(
            injection.getKind().name().toLowerCase(Locale.ROOT),
            injection.getDeclaringBean().getBeanType().getName(),
            injection.getMemberName(),
            inCreation.get().size()));
    }

    @Override
    public void traceInjectComplete(Resolution resolution, Injection injection) {
        injections.get().poll();
    }

    @Override
    public void traceContextShutdown(BeanContext beanContext) {
        finished = true;
        RECORDERS.remove(beanContext);
    }

    /**
     * Stops recording.
     *
     * @return the recording
     */
    Recording finish() {
        finished = true;
        long endEpochNanos = epochNanos(nanos());
        synchronized (creations) {
            return new Recording(startEpochNanos, endEpochNanos, List.copyOf(creations), dropped);
        }
    }

    /**
     * @param nanoTime a {@link System#nanoTime()} value
     * @return the epoch nanos of the given value
     */
    long epochNanos(long nanoTime) {
        return startEpochNanos + (nanoTime - startNanoTime);
    }

    private void register(BeanContext context) {
        if (beanContext == null) {
            beanContext = context;
            RECORDERS.putIfAbsent(context, this);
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
    record Recording(long startEpochNanos, long endEpochNanos, List<Creation> creations, int dropped) {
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
        volatile @Nullable Throwable failure;

        Creation(Class<?> beanType, @Nullable Creation parent, @Nullable InjectionPoint injection, long startNanoTime) {
            this.beanType = beanType;
            this.parent = parent;
            this.injection = injection;
            this.startNanoTime = startNanoTime;
        }

        void end(long nanoTime, @Nullable Throwable error) {
            this.failure = error;
            this.endNanoTime = nanoTime;
        }

        boolean ended() {
            return endNanoTime != 0;
        }
    }
}
