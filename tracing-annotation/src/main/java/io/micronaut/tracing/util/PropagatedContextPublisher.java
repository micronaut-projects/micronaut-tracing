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
package io.micronaut.tracing.util;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.async.propagation.ReactorPropagation;
import io.micronaut.core.propagation.PropagatedContext;
import org.reactivestreams.Publisher;
import org.reactivestreams.Subscriber;
import org.reactivestreams.Subscription;
import reactor.core.CoreSubscriber;
import reactor.core.publisher.Operators;
import reactor.util.context.Context;

import java.util.function.UnaryOperator;

/**
 * The publisher returned by a {@code NewSpan} method, in the context of the span of the method.
 *
 * <p>It is usually subscribed after the method returned, by the caller (e.g. with {@code Mono.toFuture()}
 * or by the HTTP server), with the context of the caller current. Its work is often started lazily, on
 * subscription (e.g. an HTTP client call in a {@code flatMap}), so it is subscribed with the propagated
 * context of the method current and in its Reactor context, which makes the span of the method the parent of
 * that work instead of the span of the caller. The signals are emitted to the subscriber in the propagated
 * context of the caller, so the code consuming them does not run with the span of the method current. The
 * demand ({@code request} and {@code cancel}) of the subscriber is forwarded upstream in the propagated context
 * of the method.</p>
 *
 * <p>The interceptors adapt a single result with {@code Mono.fromDirect}, not {@code Mono.from}: this publisher
 * is not a {@code Mono}, and {@code Mono.from} would cancel it after its value.</p>
 *
 * <p>Requires Reactor and {@code micronaut-core-reactive} on the classpath, which the tracing modules using it
 * provide.</p>
 *
 * @since 8.4.0
 */
@Internal
public final class PropagatedContextPublisher implements Publisher<Object> {

    private final Publisher<?> source;
    private final PropagatedContext propagatedContext;
    private final UnaryOperator<PropagatedContext> callerContext;

    private PropagatedContextPublisher(Publisher<?> source,
                                       PropagatedContext propagatedContext,
                                       UnaryOperator<PropagatedContext> callerContext) {
        this.source = source;
        this.propagatedContext = propagatedContext;
        this.callerContext = callerContext;
    }

    /**
     * Wraps the publisher returned by a {@code NewSpan} method so that it is subscribed in the propagated
     * context of the method and emits its signals in the propagated context of the caller.
     *
     * @param source            The publisher returned by the method
     * @param propagatedContext The propagated context of the method, with its span
     * @return The publisher subscribed in the propagated context of the method
     */
    public static Publisher<Object> of(Publisher<?> source, PropagatedContext propagatedContext) {
        return of(source, propagatedContext, UnaryOperator.identity());
    }

    /**
     * Wraps the publisher returned by a {@code NewSpan} method so that it is subscribed in the propagated
     * context of the method and emits its signals in the propagated context of the caller.
     *
     * <p>Propagating a context restores the thread state of its own elements only, so a caller context without
     * the tracing element of the method would leave the span of the method current during a synchronous
     * signal. The given function completes the context of the caller, on the subscribing thread, with the
     * tracing state of the caller (e.g. the current OpenTelemetry context when it has no OpenTelemetry
     * element).</p>
     *
     * @param source            The publisher returned by the method
     * @param propagatedContext The propagated context of the method, with its span
     * @param callerContext     Completes the propagated context of the caller with its tracing state
     * @return The publisher subscribed in the propagated context of the method
     */
    public static Publisher<Object> of(Publisher<?> source,
                                       PropagatedContext propagatedContext,
                                       UnaryOperator<PropagatedContext> callerContext) {
        return new PropagatedContextPublisher(source, propagatedContext, callerContext);
    }

    @SuppressWarnings("unchecked")
    @Override
    public void subscribe(Subscriber<? super Object> subscriber) {
        CoreSubscriber<? super Object> actual = Operators.toCoreSubscriber(subscriber);
        Subscriber<Object> inContext = new CallerContextSubscriber(actual,
            ReactorPropagation.addPropagatedContext(actual.currentContext(), propagatedContext),
            callerContext.apply(PropagatedContext.getOrEmpty()),
            propagatedContext);
        propagatedContext.propagate(() -> ((Publisher<Object>) source).subscribe(inContext));
    }

    /**
     * Emits the signals of the publisher of a {@code NewSpan} method to its subscriber in the propagated context
     * of the caller, and exposes the propagated context of the method to the publisher.
     *
     * @param actual        The subscriber
     * @param context       The Reactor context of the publisher, with the propagated context of the method
     * @param callerContext The propagated context of the caller, current when it subscribed
     * @param methodContext The propagated context of the method, for the demand of the subscriber
     */
    private record CallerContextSubscriber(CoreSubscriber<? super Object> actual,
                                           Context context,
                                           PropagatedContext callerContext,
                                           PropagatedContext methodContext) implements CoreSubscriber<Object> {

        @Override
        public Context currentContext() {
            return context;
        }

        // Each signal checks first and only allocates the propagating lambda when the caller context
        // has to be restored, so the usual case (already in the caller context) allocates nothing.

        @Override
        public void onSubscribe(Subscription subscription) {
            Subscription inMethodContext = new MethodContextSubscription(subscription, methodContext);
            if (inCallerContext()) {
                actual.onSubscribe(inMethodContext);
            } else {
                callerContext.propagate(() -> actual.onSubscribe(inMethodContext));
            }
        }

        @Override
        public void onNext(Object item) {
            if (inCallerContext()) {
                actual.onNext(item);
            } else {
                callerContext.propagate(() -> actual.onNext(item));
            }
        }

        @Override
        public void onError(Throwable throwable) {
            if (inCallerContext()) {
                actual.onError(throwable);
            } else {
                callerContext.propagate(() -> actual.onError(throwable));
            }
        }

        @Override
        public void onComplete() {
            if (inCallerContext()) {
                actual.onComplete();
            } else {
                callerContext.propagate(actual::onComplete);
            }
        }

        /**
         * @return whether the signal already runs in the caller context: it is bound, or both it and the
         * current context are empty
         */
        private boolean inCallerContext() {
            return callerContext.isBound() || callerContext.isEmpty() && !PropagatedContext.exists();
        }
    }

    /**
     * Forwards the demand of the subscriber upstream in the propagated context of the method, which a
     * subscriber requesting later (e.g. after {@code subscribe} returned) may not have current.
     *
     * @param subscription  The upstream subscription
     * @param methodContext The propagated context of the method
     */
    private record MethodContextSubscription(Subscription subscription,
                                             PropagatedContext methodContext) implements Subscription {

        @Override
        public void request(long n) {
            if (methodContext.isBound()) {
                subscription.request(n);
            } else {
                methodContext.propagate(() -> subscription.request(n));
            }
        }

        @Override
        public void cancel() {
            if (methodContext.isBound()) {
                subscription.cancel();
            } else {
                methodContext.propagate(subscription::cancel);
            }
        }
    }
}
