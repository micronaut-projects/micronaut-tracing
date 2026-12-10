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
package io.micronaut.tracing.opentelemetry.xray;

import io.micronaut.context.event.BeanCreatedEvent;
import io.micronaut.core.annotation.Internal;
import org.slf4j.Logger;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.CompletableFuture;
import java.util.function.UnaryOperator;

/**
 * Support for replacing SQS client beans with the OpenTelemetry wrappers.
 *
 * @since 8.0.0
 */
@Internal
final class SqsClientWrapping {

    private static final String RECEIVE_MESSAGE = "receiveMessage";

    private SqsClientWrapping() {
    }

    /**
     * The OpenTelemetry wrapper is a proxy implementing only the client interface, so it can only replace a bean
     * whose declared type that interface satisfies. A bean declared as a subtype keeps its instance.
     *
     * @param event the bean created event
     * @param clientType the SQS client interface the wrapper implements
     * @param log the logger of the listener
     * @return whether the bean can be replaced by a wrapper
     */
    static boolean canReplace(BeanCreatedEvent<?> event, Class<?> clientType, Logger log) {
        Class<?> beanType = event.getBeanDefinition().getBeanType();
        if (beanType.isAssignableFrom(clientType)) {
            return true;
        }
        if (log.isDebugEnabled()) {
            log.debug("Not wrapping {} for OpenTelemetry: the bean is declared as {}, which the {} wrapper does not implement",
                event.getBean().getClass().getSimpleName(), beanType.getName(), clientType.getSimpleName());
        }
        return false;
    }

    /**
     * Wraps an asynchronous SQS client so that cancelling a {@code receiveMessage} future also cancels the future
     * of the client. The OpenTelemetry wrapper returns a future of its own that completes from the future of the
     * client, so cancelling it alone would leave the long poll of the client running, and the messages it receives
     * invisible until their visibility timeout.
     *
     * @param client the client
     * @param instrument the OpenTelemetry wrapping
     * @return the wrapped client
     */
    static SqsAsyncClient wrapPreservingCancellation(SqsAsyncClient client, UnaryOperator<SqsAsyncClient> instrument) {
        // the OpenTelemetry wrapper calls the client it wraps on the calling thread
        ThreadLocal<CompletableFuture<?>> clientFuture = new ThreadLocal<>();
        SqsAsyncClient recording = proxy((method, args) -> {
            Object result = invoke(method, client, args);
            if (RECEIVE_MESSAGE.equals(method.getName()) && result instanceof CompletableFuture<?> future) {
                clientFuture.set(future);
            }
            return result;
        });
        SqsAsyncClient instrumented = instrument.apply(recording);
        return proxy((method, args) -> {
            if (!RECEIVE_MESSAGE.equals(method.getName())) {
                return invoke(method, instrumented, args);
            }
            try {
                Object result = invoke(method, instrumented, args);
                CompletableFuture<?> delegate = clientFuture.get();
                if (delegate != null && result instanceof CompletableFuture<?> future && future != delegate) {
                    future.whenComplete((response, error) -> {
                        if (future.isCancelled()) {
                            delegate.cancel(true);
                        }
                    });
                }
                return result;
            } finally {
                clientFuture.remove();
            }
        });
    }

    private static SqsAsyncClient proxy(Invocation invocation) {
        return (SqsAsyncClient) Proxy.newProxyInstance(SqsAsyncClient.class.getClassLoader(),
            new Class<?>[] {SqsAsyncClient.class}, (proxy, method, args) -> invocation.invoke(method, args));
    }

    private static Object invoke(Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    @FunctionalInterface
    private interface Invocation {
        Object invoke(Method method, Object[] args) throws Throwable;
    }
}
