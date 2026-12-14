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
package io.micronaut.tracing.opentracing.instrument.http;

import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpMethod;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MutableHttpHeaders;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.annotation.Filter;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.http.cookie.Cookie;
import io.micronaut.http.filter.ClientFilterChain;
import io.micronaut.http.filter.HttpClientFilter;
import io.opentracing.Span;
import io.opentracing.SpanContext;
import io.opentracing.Tracer;
import io.opentracing.Tracer.SpanBuilder;
import io.opentracing.noop.NoopTracer;
import org.jspecify.annotations.Nullable;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static io.micronaut.tracing.opentracing.instrument.http.AbstractOpenTracingFilter.CLIENT_PATH;
import static io.micronaut.tracing.opentracing.instrument.http.TraceRequestAttributes.CURRENT_SPAN;
import static io.micronaut.tracing.opentracing.instrument.http.TraceRequestAttributes.CURRENT_SPAN_CONTEXT;
import static io.opentracing.propagation.Format.Builtin.HTTP_HEADERS;
import static io.opentracing.tag.Tags.SPAN_KIND;
import static io.opentracing.tag.Tags.SPAN_KIND_CLIENT;

/**
 * An HTTP client instrumentation filter that uses Open Tracing.
 *
 * @author graemerocher
 * @since 1.0
 * @deprecated OpenTracing is archived. Use Micronaut Tracing OpenTelemetry HTTP instead. See the
 * "Migrating from OpenTracing" section of the user guide.
 */
@Deprecated(since = "8.4.0", forRemoval = true)
@Internal
@Filter(CLIENT_PATH)
@Requires(beans = Tracer.class)
@Requires(missingBeans = NoopTracer.class)
public final class OpenTracingClientFilter extends AbstractOpenTracingFilter implements HttpClientFilter {

    /**
     * Initialize the open tracing client filter with tracer and exclusion configuration.
     *
     * @param tracer            the tracer for span creation and configuring across arbitrary transports
     * @param conversionService the {@code ConversionService} instance
     * @param exclusionsConfig  The {@link TracingExclusionsConfiguration}
     */
    public OpenTracingClientFilter(Tracer tracer,
                                   ConversionService conversionService,
                                   @Nullable TracingExclusionsConfiguration exclusionsConfig) {
        super(tracer, conversionService, exclusionsConfig == null ? null : exclusionsConfig.exclusionTest());
    }

    @Override
    public Publisher<? extends HttpResponse<?>> doFilter(MutableHttpRequest<?> request,
                                                         ClientFilterChain chain) {

        if (shouldExclude(request.getPath())) {
            return chain.proceed(request);
        }

        // the parent is the span active when the request is filtered. The caller's propagated context is captured
        // with it, since the publisher can be subscribed on another thread after the caller's scope is closed.
        // Each subscription, for example a retry, is a separate attempt with its own span
        Span currentSpan = tracer.activeSpan();
        PropagatedContext callerContext = PropagatedContext.getOrEmpty();
        AtomicInteger attemptsInFlight = new AtomicInteger();
        // taken before the request is handed to the chain, which can change it while an attempt is in flight
        RequestTemplate template = RequestTemplate.of(request);
        return Mono.defer(() -> {
            // an attempt that overlaps one still in flight gets its own copy of the request, so that it does not
            // replace the trace headers and span attributes of the earlier attempt while that one is being sent
            MutableHttpRequest<?> attemptRequest = attemptsInFlight.getAndIncrement() == 0 ? request : template.copy();
            SpanContext activeContext = currentSpan == null ? null : currentSpan.context();
            SpanBuilder spanBuilder = newSpan(attemptRequest, activeContext);
            if (currentSpan != null) {
                spanBuilder.asChildOf(currentSpan);
            }
            Span span = spanBuilder.start();
            span.setTag(TAG_HTTP_CLIENT, true);
            span.setTag(SPAN_KIND.getKey(), SPAN_KIND_CLIENT);
            attemptRequest.setAttribute(CURRENT_SPAN_CONTEXT, span.context());
            attemptRequest.setAttribute(CURRENT_SPAN, span);

            PropagatedContext propagatedContext = propagationContext(callerContext, span);
            tracer.inject(span.context(), HTTP_HEADERS, new HttpHeadersTextMap(attemptRequest.getHeaders()));
            // the handlers wrap the deferred chain, so that they also see an exception thrown by chain.proceed
            return propagateOnSubscribe(propagatedContext, () -> Mono.<HttpResponse<?>>from(chain.proceed(attemptRequest)))
                .doOnNext(httpResponse -> setResponseTags(attemptRequest, httpResponse, span))
                .doOnError(throwable -> {
                    if (throwable instanceof HttpClientResponseException e) {
                        // the status only: setErrorTags logs the single error event, with the exception details
                        setStatusTags(span, e.getResponse().code());
                    }
                    setErrorTags(span, throwable);
                })
                .doFinally(signalType -> {
                    attemptsInFlight.decrementAndGet();
                    span.finish();
                });
        });
    }

    /**
     * The method, URI, headers, attributes and body of a request as the filter received it, copied for an attempt
     * that overlaps another.
     *
     * @param method     The method
     * @param uri        The URI
     * @param methodName The method name
     * @param headers    The headers, except the cookies
     * @param cookies    The values of the {@code Cookie} header
     * @param cookiesByName Whether every cookie has a distinct name, so that the cookies can be added by name
     * @param attributes The attributes
     * @param body       The body
     */
    private record RequestTemplate(HttpMethod method,
                                   String uri,
                                   String methodName,
                                   List<Map.Entry<String, String>> headers,
                                   List<String> cookies,
                                   boolean cookiesByName,
                                   Map<String, Object> attributes,
                                   @Nullable Object body) {

        static RequestTemplate of(MutableHttpRequest<?> request) {
            List<Map.Entry<String, String>> headers = new ArrayList<>();
            List<String> cookies = new ArrayList<>();
            request.getHeaders().forEach((name, values) -> values.forEach(value -> {
                if (HttpHeaders.COOKIE.equalsIgnoreCase(name)) {
                    cookies.add(value);
                } else {
                    headers.add(Map.entry(name, value));
                }
            }));
            Map<String, Object> attributes = new LinkedHashMap<>();
            request.getAttributes().forEach(attributes::put);
            return new RequestTemplate(request.getMethod(), request.getUri().toString(), request.getMethodName(),
                headers, cookies, cookiesByName(cookies), attributes, request.getBody().orElse(null));
        }

        /**
         * Whether the cookies can be added one by one by name: every cookie has a name and no two share one. The
         * request keeps one cookie per name, so cookies that share a name are only preserved as the header values.
         *
         * @param cookieHeaders The values of the {@code Cookie} header
         * @return Whether the cookies can be added by name
         */
        private static boolean cookiesByName(List<String> cookieHeaders) {
            Set<String> names = new HashSet<>();
            for (String header : cookieHeaders) {
                for (String cookie : header.split(";")) {
                    if (cookie.isBlank()) {
                        continue;
                    }
                    int separator = cookie.indexOf('=');
                    String name = separator < 0 ? "" : cookie.substring(0, separator).trim();
                    if (name.isEmpty() || !names.add(name)) {
                        return false;
                    }
                }
            }
            return true;
        }

        MutableHttpRequest<Object> copy() {
            MutableHttpRequest<Object> copy = HttpRequest.create(method, uri, methodName);
            MutableHttpHeaders copyHeaders = copy.getHeaders();
            headers.forEach(header -> copyHeaders.add(header.getKey(), header.getValue()));
            if (cookiesByName) {
                // added as cookies rather than as a header, so that a cookie added by a filter keeps them
                for (String header : cookies) {
                    for (String cookie : header.split(";")) {
                        if (!cookie.isBlank()) {
                            int separator = cookie.indexOf('=');
                            copy.cookie(Cookie.of(cookie.substring(0, separator).trim(), cookie.substring(separator + 1).trim()));
                        }
                    }
                }
            } else {
                // the values as received, since adding the cookies by name would keep only one per name
                cookies.forEach(header -> copyHeaders.add(HttpHeaders.COOKIE, header));
            }
            attributes.forEach(copy::setAttribute);
            if (body != null) {
                copy.body(body);
            }
            return copy;
        }
    }
}
