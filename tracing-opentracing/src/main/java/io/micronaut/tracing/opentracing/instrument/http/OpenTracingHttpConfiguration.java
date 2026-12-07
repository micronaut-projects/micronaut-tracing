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
package io.micronaut.tracing.opentracing.instrument.http;

import io.micronaut.context.annotation.ConfigurationProperties;

/**
 * The configuration of the OpenTracing HTTP filters.
 *
 * @author Graeme Rocher
 * @since 8.4.0
 * @deprecated OpenTracing is archived. Use Micronaut Tracing OpenTelemetry HTTP instead. See the
 * "Migrating from OpenTracing" section of the user guide.
 */
@Deprecated(since = "8.4.0", forRemoval = true)
@ConfigurationProperties(OpenTracingHttpConfiguration.PREFIX)
public class OpenTracingHttpConfiguration {

    /**
     * The configuration prefix.
     */
    public static final String PREFIX = "tracing.opentracing";

    /**
     * The default boolean-error-tag value.
     */
    public static final boolean DEFAULT_BOOLEAN_ERROR_TAG = false;

    private boolean booleanErrorTag = DEFAULT_BOOLEAN_ERROR_TAG;

    /**
     * @return whether the {@code error} tag is the boolean {@code true} of the OpenTracing semantic conventions
     */
    public boolean isBooleanErrorTag() {
        return booleanErrorTag;
    }

    /**
     * Sets the {@code error} tag of a failed request span to the boolean {@code true} defined by the OpenTracing
     * semantic conventions, which Jaeger requires to mark a span as failed, and records the error details as a
     * span log event. Only a status of 400 or above, or an exception, is a failure. Default
     * {@value #DEFAULT_BOOLEAN_ERROR_TAG}: the tag holds the error message.
     *
     * @param booleanErrorTag whether to use a boolean error tag
     */
    public void setBooleanErrorTag(boolean booleanErrorTag) {
        this.booleanErrorTag = booleanErrorTag;
    }
}
