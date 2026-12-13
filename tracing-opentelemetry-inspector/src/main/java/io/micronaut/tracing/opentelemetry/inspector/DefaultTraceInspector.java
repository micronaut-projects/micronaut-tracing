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
package io.micronaut.tracing.opentelemetry.inspector;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Nullable;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.KeyValue;
import io.opentelemetry.api.common.Value;
import io.opentelemetry.api.common.ValueType;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.sdk.trace.data.EventData;
import io.opentelemetry.sdk.trace.data.LinkData;
import io.opentelemetry.sdk.trace.data.SpanData;
import jakarta.inject.Singleton;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The default {@link TraceInspector}: groups ended spans by trace id and keeps the most recent completed
 * traces in a bounded buffer.
 *
 * <p>Memory is bounded by {@link TraceInspectorConfiguration#getMaxTraces()} completed traces plus
 * {@link TraceInspectorConfiguration#getMaxPendingTraces()} pending traces, each with at most
 * {@link TraceInspectorConfiguration#getMaxSpansPerTrace()} spans (plus their earliest-starting local root span), string
 * attribute values of at most {@link TraceInspectorConfiguration#getMaxAttributeLength()} characters, array
 * attribute values of at most {@link TraceInspectorConfiguration#getMaxAttributeArrayLength()} elements, and span
 * and event names, attribute keys, instrumentation scope names and service names of at most 1024 characters.
 * The number of attributes, events and links per span is bounded by the OpenTelemetry SDK span limits.</p>
 *
 * @since 8.4.0
 */
@Internal
@Singleton
public final class DefaultTraceInspector implements TraceInspector {

    /**
     * The maximum number of nested levels of a complex attribute value that are rendered.
     */
    private static final int MAX_VALUE_DEPTH = 8;
    private static final AttributeKey<String> SERVICE_NAME = AttributeKey.stringKey("service.name");
    private static final AttributeKey<String> HTTP_REQUEST_METHOD = AttributeKey.stringKey("http.request.method");
    private static final AttributeKey<String> HTTP_ROUTE = AttributeKey.stringKey("http.route");
    private static final AttributeKey<String> URL_PATH = AttributeKey.stringKey("url.path");
    private static final AttributeKey<Long> HTTP_RESPONSE_STATUS_CODE = AttributeKey.longKey("http.response.status_code");
    /**
     * The maximum length of span and event names.
     */
    private static final int MAX_NAME_LENGTH = 1_024;

    private final int maxSpansPerTrace;
    private final int maxAttributeLength;
    private final int maxAttributeArrayLength;
    private final Object lock = new Object();
    /**
     * Traces whose local root span has not ended yet, oldest first. Guarded by {@link #lock}.
     */
    private final LinkedHashMap<String, TraceBuffer> pending;
    /**
     * Completed traces, in completion order. Guarded by {@link #lock}.
     */
    private final LinkedHashMap<String, TraceBuffer> completed;

    /**
     * @param configuration the configuration
     */
    public DefaultTraceInspector(TraceInspectorConfiguration configuration) {
        this.maxSpansPerTrace = configuration.getMaxSpansPerTrace();
        this.maxAttributeLength = configuration.getMaxAttributeLength();
        this.maxAttributeArrayLength = configuration.getMaxAttributeArrayLength();
        int maxTraces = configuration.getMaxTraces();
        int maxPendingTraces = configuration.getMaxPendingTraces();
        this.pending = new LinkedHashMap<>() {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, TraceBuffer> eldest) {
                return size() > maxPendingTraces;
            }
        };
        this.completed = new LinkedHashMap<>() {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, TraceBuffer> eldest) {
                return size() > maxTraces;
            }
        };
    }

    /**
     * Records an ended span.
     *
     * @param spanData the span data
     */
    void recordSpan(SpanData spanData) {
        String traceId = spanData.getTraceId();
        InspectedSpan span = toInspectedSpan(spanData);
        String serviceName = spanData.getResource().getAttribute(SERVICE_NAME);
        if (serviceName != null) {
            serviceName = truncateName(serviceName);
        }
        synchronized (lock) {
            TraceBuffer trace = completed.get(traceId);
            if (trace != null) {
                // a late span of a retained trace, or another local root span of the same trace
                trace.add(span, serviceName, maxSpansPerTrace);
                return;
            }
            if (span.isLocalRoot()) {
                trace = pending.remove(traceId);
                if (trace == null) {
                    trace = new TraceBuffer(traceId);
                }
                trace.add(span, serviceName, maxSpansPerTrace);
                completed.put(traceId, trace);
            } else {
                pending.computeIfAbsent(traceId, TraceBuffer::new).add(span, serviceName, maxSpansPerTrace);
            }
        }
    }

    @Override
    public List<TraceSummary> traces(TraceQuery query) {
        List<TraceSummary> summaries = new ArrayList<>();
        synchronized (lock) {
            for (TraceBuffer trace : completed.values()) {
                summaries.add(trace.summary());
            }
        }
        Collections.reverse(summaries);
        List<TraceSummary> result = new ArrayList<>();
        int limit = query.limit();
        for (TraceSummary summary : summaries) {
            if (query.matches(summary)) {
                result.add(summary);
                if (limit > 0 && result.size() >= limit) {
                    break;
                }
            }
        }
        return Collections.unmodifiableList(result);
    }

    @Override
    public Optional<InspectedTrace> trace(String traceId) {
        TraceSummary summary;
        List<InspectedSpan> spans;
        synchronized (lock) {
            TraceBuffer trace = completed.get(traceId);
            if (trace == null) {
                return Optional.empty();
            }
            summary = trace.summary();
            spans = new ArrayList<>(trace.spans);
        }
        spans.sort(Comparator.comparingLong(InspectedSpan::startEpochNanos));
        return Optional.of(new InspectedTrace(summary, Collections.unmodifiableList(spans)));
    }

    @Override
    public void clear() {
        synchronized (lock) {
            pending.clear();
            completed.clear();
        }
    }

    private InspectedSpan toInspectedSpan(SpanData spanData) {
        SpanContext parent = spanData.getParentSpanContext();
        boolean hasParent = parent.isValid();
        List<EventData> eventData = spanData.getEvents();
        List<InspectedSpan.Event> events = new ArrayList<>(eventData.size());
        for (EventData event : eventData) {
            events.add(new InspectedSpan.Event(truncateName(event.getName()), event.getEpochNanos(), toMap(event.getAttributes())));
        }
        List<LinkData> linkData = spanData.getLinks();
        List<InspectedSpan.Link> links = new ArrayList<>(linkData.size());
        for (LinkData link : linkData) {
            SpanContext linked = link.getSpanContext();
            links.add(new InspectedSpan.Link(linked.getTraceId(), linked.getSpanId(), toMap(link.getAttributes())));
        }
        String description = spanData.getStatus().getDescription();
        return new InspectedSpan(
            spanData.getSpanId(),
            hasParent ? parent.getSpanId() : null,
            hasParent && parent.isRemote(),
            truncateName(spanData.getName()),
            spanData.getKind().name(),
            spanData.getStartEpochNanos(),
            spanData.getEndEpochNanos(),
            spanData.getStatus().getStatusCode().name(),
            description == null || description.isEmpty() ? null : truncate(description),
            truncateName(spanData.getInstrumentationScopeInfo().getName()),
            toMap(spanData.getAttributes()),
            Collections.unmodifiableList(events),
            Collections.unmodifiableList(links)
        );
    }

    private Map<String, Object> toMap(Attributes attributes) {
        if (attributes.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Object> map = LinkedHashMap.newLinkedHashMap(attributes.size());
        attributes.forEach((key, value) -> map.put(truncateName(key.getKey()), truncateValue(value)));
        return Collections.unmodifiableMap(map);
    }

    /**
     * Copies an attribute value with bounded size. Only immutable scalars are kept as they are: any other value,
     * such as a complex {@code Value} attribute (bytes, a map, nested arrays), is retained as a truncated string,
     * so it can neither exceed the limits nor expose a mutable object of the application (e.g. a
     * {@code ByteBuffer}).
     *
     * @param value the attribute value
     * @return the bounded copy
     */
    private Object truncateValue(Object value) {
        if (value instanceof List<?> list) {
            int size = Math.min(list.size(), maxAttributeArrayLength);
            List<Object> truncated = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                truncated.add(truncateScalar(list.get(i)));
            }
            return Collections.unmodifiableList(truncated);
        }
        return truncateScalar(value);
    }

    private Object truncateScalar(@Nullable Object value) {
        if (value instanceof Long || value instanceof Double || value instanceof Boolean) {
            return value;
        }
        if (value instanceof String string) {
            return truncate(string);
        }
        if (value instanceof Value<?> complex) {
            return render(complex);
        }
        return truncate(String.valueOf(value));
    }

    /**
     * Renders a complex value as {@link Value#asString()} does, as a string of at most {@code maxAttributeLength}
     * characters. Unlike {@link Value#asString()}, the rendering stops at the limit and at {@link #MAX_VALUE_DEPTH}
     * nested levels, so neither a large value (e.g. a big byte array or map) nor a deeply nested one costs more than
     * the limit. A value that fits is rendered exactly as {@link Value#asString()} renders it: a top-level scalar as
     * its plain string (an empty value as an empty string), arrays and maps as JSON.
     *
     * @param value the complex value
     * @return the bounded rendering
     */
    private String render(Value<?> value) {
        StringBuilder out = new StringBuilder(Math.min(maxAttributeLength, 64));
        switch (value.getType()) {
            case STRING -> appendBounded(out, (String) value.getValue());
            case BYTES -> appendBytes(out, (ByteBuffer) value.getValue());
            case ARRAY, KEY_VALUE_LIST -> appendJson(out, value, 0);
            case EMPTY -> {
                // an empty value is the empty string
            }
            default -> appendBounded(out, String.valueOf(value.getValue()));
        }
        return truncate(out.toString());
    }

    private void appendJson(StringBuilder out, Value<?> value, int depth) {
        if (out.length() >= maxAttributeLength) {
            return;
        }
        ValueType type = value.getType();
        if (depth >= MAX_VALUE_DEPTH && (type == ValueType.ARRAY || type == ValueType.KEY_VALUE_LIST)) {
            out.append("...");
            return;
        }
        switch (type) {
            case STRING -> appendQuoted(out, (String) value.getValue());
            case BYTES -> {
                out.append('"');
                appendBytes(out, (ByteBuffer) value.getValue());
                out.append('"');
            }
            case DOUBLE -> appendDouble(out, (Double) value.getValue());
            case ARRAY -> appendArray(out, (List<?>) value.getValue(), depth);
            case KEY_VALUE_LIST -> appendKeyValues(out, (List<?>) value.getValue(), depth);
            case EMPTY -> out.append("null");
            default -> appendBounded(out, String.valueOf(value.getValue()));
        }
    }

    private void appendDouble(StringBuilder out, double value) {
        if (Double.isFinite(value)) {
            appendBounded(out, Double.toString(value));
        } else {
            // JSON has no number for NaN and the infinities: they are strings
            appendQuoted(out, Double.toString(value));
        }
    }

    private void appendArray(StringBuilder out, List<?> elements, int depth) {
        out.append('[');
        for (int i = 0; i < elements.size() && out.length() < maxAttributeLength; i++) {
            if (i > 0) {
                out.append(',');
            }
            appendJson(out, (Value<?>) elements.get(i), depth + 1);
        }
        out.append(']');
    }

    private void appendKeyValues(StringBuilder out, List<?> entries, int depth) {
        out.append('{');
        for (int i = 0; i < entries.size() && out.length() < maxAttributeLength; i++) {
            if (i > 0) {
                out.append(',');
            }
            KeyValue entry = (KeyValue) entries.get(i);
            appendQuoted(out, entry.getKey());
            out.append(':');
            appendJson(out, entry.getValue(), depth + 1);
        }
        out.append('}');
    }

    private void appendBounded(StringBuilder out, String value) {
        int remaining = maxAttributeLength - out.length();
        if (remaining > 0) {
            out.append(value, 0, Math.min(value.length(), remaining));
        }
    }

    /**
     * Appends a JSON string, escaped as {@link Value#asString()} escapes it.
     */
    private void appendQuoted(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0; i < value.length() && out.length() < maxAttributeLength; i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < ' ') {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    private void appendBytes(StringBuilder out, ByteBuffer bytes) {
        // base64 as Value#asString, of only as many bytes as fit: 3 bytes take 4 characters
        int remaining = Math.max(0, maxAttributeLength - out.length());
        int length = Math.min(bytes.remaining(), (remaining / 4 + 1) * 3);
        byte[] prefix = new byte[length];
        // a duplicate leaves the position of the application's buffer unchanged
        bytes.duplicate().get(prefix);
        out.append(Base64.getEncoder().encodeToString(prefix));
    }

    private String truncate(String value) {
        return value.length() > maxAttributeLength ? value.substring(0, maxAttributeLength) : value;
    }

    private static String truncateName(String name) {
        return name.length() > MAX_NAME_LENGTH ? name.substring(0, MAX_NAME_LENGTH) : name;
    }

    /**
     * The spans of one trace. Guarded by the lock of the enclosing inspector.
     */
    private static final class TraceBuffer {

        private final String traceId;
        private final List<InspectedSpan> spans = new ArrayList<>();
        private int droppedSpanCount;
        private boolean error;
        private long startEpochNanos = Long.MAX_VALUE;
        private long endEpochNanos = Long.MIN_VALUE;
        @Nullable
        private InspectedSpan root;
        @Nullable
        private String rootServiceName;

        TraceBuffer(String traceId) {
            this.traceId = traceId;
        }

        void add(InspectedSpan span, @Nullable String serviceName, int maxSpans) {
            boolean localRoot = span.isLocalRoot();
            // a dropped span still marks the trace as failed
            error |= span.isError();
            // the earliest-starting local root span is always kept so that the summary reflects the request
            boolean newRoot = localRoot && (root == null || span.startEpochNanos() < root.startEpochNanos());
            if (spans.size() >= maxSpans) {
                if (!newRoot) {
                    droppedSpanCount++;
                    return;
                }
                if (root != null) {
                    // at capacity, an earlier local root that completes later takes the place of the previous one,
                    // and the end of the trace is the latest end of the retained spans
                    spans.remove(root);
                    droppedSpanCount++;
                    endEpochNanos = Long.MIN_VALUE;
                    for (InspectedSpan retained : spans) {
                        endEpochNanos = Math.max(endEpochNanos, retained.endEpochNanos());
                    }
                }
            }
            spans.add(span);
            startEpochNanos = Math.min(startEpochNanos, span.startEpochNanos());
            endEpochNanos = Math.max(endEpochNanos, span.endEpochNanos());
            if (newRoot) {
                root = span;
                rootServiceName = serviceName;
            }
        }

        TraceSummary summary() {
            InspectedSpan summarySpan = root != null ? root : spans.get(0);
            Map<String, Object> attributes = summarySpan.attributes();
            Object status = attributes.get(HTTP_RESPONSE_STATUS_CODE.getKey());
            return new TraceSummary(
                traceId,
                summarySpan.name(),
                rootServiceName,
                stringAttribute(attributes, HTTP_REQUEST_METHOD),
                stringAttribute(attributes, HTTP_ROUTE),
                stringAttribute(attributes, URL_PATH),
                status instanceof Number number ? number.intValue() : null,
                startEpochNanos,
                endEpochNanos - startEpochNanos,
                spans.size(),
                droppedSpanCount,
                error
            );
        }

        @Nullable
        private static String stringAttribute(Map<String, Object> attributes, AttributeKey<String> key) {
            return attributes.get(key.getKey()) instanceof String value ? value : null;
        }
    }
}
