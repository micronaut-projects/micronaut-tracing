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

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.MutableHttpHeaders;
import io.opentracing.propagation.TextMap;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * A {@code TextMap} implementations for the headers.
 *
 * @author graemerocher
 * @since 1.0
 * @deprecated OpenTracing is archived. Use Micronaut Tracing OpenTelemetry HTTP instead.
 */
@Deprecated(since = "8.4.0", forRemoval = true)
@Internal
class HttpHeadersTextMap implements TextMap {

    private final HttpHeaders headers;

    /**
     * Constructor.
     *
     * @param headers the headers
     */
    HttpHeadersTextMap(HttpHeaders headers) {
        this.headers = headers;
    }

    /**
     * Iterates the first value of each header. Headers without any value are skipped, so every entry has a
     * value.
     *
     * @return the iterator
     */
    @Override
    public Iterator<Map.Entry<String, String>> iterator() {
        Iterator<Map.Entry<String, List<String>>> i = headers.iterator();
        return new Iterator<>() {

            private Map.@Nullable Entry<String, List<String>> nextEntry = advance();

            private Map.@Nullable Entry<String, List<String>> advance() {
                while (i.hasNext()) {
                    Map.Entry<String, List<String>> candidate = i.next();
                    if (CollectionUtils.isNotEmpty(candidate.getValue())) {
                        return candidate;
                    }
                }
                return null;
            }

            @Override
            public boolean hasNext() {
                return nextEntry != null;
            }

            @Override
            public Map.Entry<String, String> next() {
                Map.Entry<String, List<String>> entry = nextEntry;
                if (entry == null) {
                    throw new NoSuchElementException();
                }
                nextEntry = advance();
                return new Map.Entry<>() {

                    private String value = entry.getValue().get(0);

                    @Override
                    public String getKey() {
                        return entry.getKey();
                    }

                    @Override
                    public String getValue() {
                        return value;
                    }

                    @Override
                    public String setValue(String newValue) {
                        String previous = value;
                        entry.setValue(Collections.singletonList(newValue));
                        value = newValue;
                        return previous;
                    }
                };
            }
        };
    }

    @Override
    public void put(String key, String value) {
        if (headers instanceof MutableHttpHeaders mutableHttpHeaders) {
            mutableHttpHeaders.set(key, value);
        }
    }
}
