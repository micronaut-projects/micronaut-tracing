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
package io.micronaut.tracing.opentelemetry.instrument.http.server;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.instrumentation.api.instrumenter.SpanStatusBuilder;
import io.opentelemetry.instrumentation.api.instrumenter.SpanStatusExtractor;
import io.opentelemetry.instrumentation.api.semconv.http.HttpSpanStatusExtractor;

/**
 * The default {@link SpanStatusExtractor} of the HTTP server spans: as Micronaut always did, a response with a
 * {@code 4xx} or {@code 5xx} status marks the span as failed; otherwise the status follows the
 * {@link HttpSpanStatusExtractor} of the OpenTelemetry HTTP semantic conventions. Replace the bean qualified with
 * {@link MicronautHttpServerTelemetryFactory.Server} to choose another status.
 *
 * @since 8.4.0
 */
@Internal
enum MicronautHttpServerSpanStatusExtractor implements SpanStatusExtractor<HttpRequest<Object>, HttpResponse<Object>> {

    INSTANCE;

    private static final int FIRST_ERROR_STATUS = 400;

    private final SpanStatusExtractor<HttpRequest<Object>, HttpResponse<Object>> semanticConventions =
        HttpSpanStatusExtractor.create(MicronautHttpServerAttributesGetter.INSTANCE);

    @Override
    public void extract(SpanStatusBuilder spanStatusBuilder,
                        HttpRequest<Object> request,
                        @Nullable HttpResponse<Object> response,
                        @Nullable Throwable error) {
        if (response != null && response.code() >= FIRST_ERROR_STATUS) {
            spanStatusBuilder.setStatus(StatusCode.ERROR);
        } else {
            semanticConventions.extract(spanStatusBuilder, request, response, error);
        }
    }
}
