package io.micronaut.tracing.opentelemetry.inspector

import io.micronaut.context.ApplicationContext
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.api.common.KeyValue
import io.opentelemetry.api.common.Value
import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.SpanContext
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.api.trace.TraceFlags
import io.opentelemetry.api.trace.TraceState
import io.opentelemetry.api.trace.Tracer
import io.opentelemetry.context.Context
import io.opentelemetry.context.Scope
import spock.lang.AutoCleanup
import spock.lang.Specification

import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

class TraceInspectorSpec extends Specification {

    @AutoCleanup
    ApplicationContext context

    TraceInspector inspector
    Tracer tracer

    void start(Map<String, Object> properties = [:]) {
        context = ApplicationContext.run(['tracing.opentelemetry.inspector.enabled': true] + properties)
        inspector = context.getBean(TraceInspector)
        tracer = context.getBean(OpenTelemetry).getTracer("test")
    }

    void "a trace is completed when its local root span ends"() {
        given:
        start()

        when:
        Span root = tracer.spanBuilder("root").setSpanKind(SpanKind.SERVER).startSpan()
        Span child
        try (Scope ignored = root.makeCurrent()) {
            child = tracer.spanBuilder("child").setSpanKind(SpanKind.CLIENT).startSpan()
            child.end()
        }

        then: 'the child is pending'
        inspector.traces().isEmpty()

        when:
        root.end()
        List<TraceSummary> traces = inspector.traces()

        then:
        traces.size() == 1
        traces[0].traceId() == root.spanContext.traceId
        traces[0].name() == "root"
        traces[0].spanCount() == 2
        traces[0].droppedSpanCount() == 0
        !traces[0].error()
        traces[0].durationNanos() > 0

        when:
        InspectedTrace trace = inspector.trace(root.spanContext.traceId).get()

        then:
        trace.summary() == traces[0]
        trace.spans()*.name() == ["root", "child"]
        trace.spans()[0].parentSpanId() == null
        trace.spans()[0].kind() == "SERVER"
        trace.spans()[0].isLocalRoot()
        trace.spans()[1].parentSpanId() == root.spanContext.spanId
        trace.spans()[1].spanId() == child.spanContext.spanId
        trace.spans()[1].kind() == "CLIENT"
        trace.spans()[1].instrumentationScope() == "test"
        !inspector.trace("00000000000000000000000000000001").present
    }

    void "spans ending after the local root are added to the retained trace"() {
        given:
        start()

        when:
        Span root = tracer.spanBuilder("root").startSpan()
        Span late = tracer.spanBuilder("late").setParent(Context.root().with(root)).startSpan()
        root.end()
        late.end()

        then:
        inspector.traces().size() == 1
        inspector.traces()[0].spanCount() == 2
        inspector.trace(root.spanContext.traceId).get().spans()*.name() == ["root", "late"]
    }

    void "a span with a remote parent is a local root"() {
        given:
        start()
        SpanContext remote = SpanContext.createFromRemoteParent(
            "0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331", TraceFlags.sampled, TraceState.default)

        when:
        Span server = tracer.spanBuilder("server").setSpanKind(SpanKind.SERVER)
            .setParent(Context.root().with(Span.wrap(remote))).startSpan()
        server.end()

        then:
        inspector.traces()*.traceId() == ["0af7651916cd43dd8448eb211c80319c"]
        with(inspector.trace("0af7651916cd43dd8448eb211c80319c").get().spans()[0]) {
            parentSpanId() == "b7ad6b7169203331"
            remoteParent()
            isLocalRoot()
        }
    }

    void "the oldest completed traces are evicted"() {
        given:
        start('tracing.opentelemetry.inspector.max-traces': 3)

        when:
        List<String> ids = (1..5).collect {
            Span span = tracer.spanBuilder("trace-$it").startSpan()
            span.end()
            span.spanContext.traceId
        }

        then: 'newest first'
        inspector.traces()*.name() == ["trace-5", "trace-4", "trace-3"]
        !inspector.trace(ids[0]).present
        !inspector.trace(ids[1]).present
        inspector.trace(ids[4]).present
    }

    void "the oldest pending traces are discarded"() {
        given:
        start('tracing.opentelemetry.inspector.max-pending-traces': 2)

        when:
        List<Span> roots = (1..3).collect { tracer.spanBuilder("root-$it").startSpan() }
        roots.each { root -> tracer.spanBuilder("child").setParent(Context.root().with(root)).startSpan().end() }
        roots.each { it.end() }

        then:
        inspector.traces()*.name() == ["root-3", "root-2", "root-1"]
        inspector.traces()*.spanCount() == [2, 2, 1]
    }

    void "the number of spans per trace is capped"() {
        given:
        start('tracing.opentelemetry.inspector.max-spans-per-trace': 3)

        when:
        Span root = tracer.spanBuilder("root").startSpan()
        5.times { tracer.spanBuilder("child-$it").setParent(Context.root().with(root)).startSpan().end() }
        root.end()
        tracer.spanBuilder("late").setParent(Context.root().with(root)).startSpan().end()
        TraceSummary summary = inspector.traces()[0]

        then: 'the local root span is always kept'
        summary.name() == "root"
        summary.spanCount() == 4
        summary.droppedSpanCount() == 3
        inspector.trace(summary.traceId()).get().spans()*.name() == ["root", "child-0", "child-1", "child-2"]
    }

    void "at capacity the earliest-starting local root is the summary source, whichever completes first"() {
        given:
        start('tracing.opentelemetry.inspector.max-spans-per-trace': 1)
        SpanContext remote = SpanContext.createFromRemoteParent(
            "0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331", TraceFlags.sampled, TraceState.default)
        Context parent = Context.root().with(Span.wrap(remote))

        when: 'the inner request finishes before the outer one that started earlier'
        Span outer = tracer.spanBuilder("outer").setParent(parent).setAttribute("http.route", "/outer").startSpan()
        Span inner = tracer.spanBuilder("inner").setParent(parent).setAttribute("http.route", "/inner").startSpan()
        inner.end()
        outer.end()
        TraceSummary summary = inspector.traces()[0]

        then:
        summary.name() == "outer"
        summary.httpRoute() == "/outer"
        summary.spanCount() == 1
        summary.droppedSpanCount() == 1
        inspector.trace(summary.traceId()).get().spans()*.name() == ["outer"]
    }

    void "the duration of a trace covers its retained spans when an earlier local root replaces another"() {
        given:
        start('tracing.opentelemetry.inspector.max-spans-per-trace': 1)
        SpanContext remote = SpanContext.createFromRemoteParent(
            "0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331", TraceFlags.sampled, TraceState.default)
        Context parent = Context.root().with(Span.wrap(remote))
        long base = TimeUnit.SECONDS.toNanos(1_000_000)

        when: 'a root covering 20-50 ms is recorded before an earlier one covering 10-30 ms'
        tracer.spanBuilder("later").setParent(parent).setStartTimestamp(base + ms(20), TimeUnit.NANOSECONDS).startSpan()
            .end(base + ms(50), TimeUnit.NANOSECONDS)
        tracer.spanBuilder("earlier").setParent(parent).setStartTimestamp(base + ms(10), TimeUnit.NANOSECONDS).startSpan()
            .end(base + ms(30), TimeUnit.NANOSECONDS)
        TraceSummary summary = inspector.traces()[0]

        then:
        summary.name() == "earlier"
        summary.durationNanos() == ms(20)
        inspector.traces(TraceQuery.builder().minDuration(Duration.ofMillis(21)).build()).isEmpty()
    }

    void "the duration of a trace covers a retained child that ends after the local root that replaces its own"() {
        given:
        start('tracing.opentelemetry.inspector.max-spans-per-trace': 2)
        SpanContext remote = SpanContext.createFromRemoteParent(
            "0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331", TraceFlags.sampled, TraceState.default)
        Context parent = Context.root().with(Span.wrap(remote))
        long base = TimeUnit.SECONDS.toNanos(1_000_000)

        when: 'a root covering 20-50 ms and its child ending at 40 ms are recorded before an earlier root covering 10-30 ms'
        Span later = tracer.spanBuilder("later").setParent(parent).setStartTimestamp(base + ms(20), TimeUnit.NANOSECONDS).startSpan()
        tracer.spanBuilder("child").setParent(Context.root().with(later)).setStartTimestamp(base + ms(25), TimeUnit.NANOSECONDS).startSpan()
            .end(base + ms(40), TimeUnit.NANOSECONDS)
        later.end(base + ms(50), TimeUnit.NANOSECONDS)
        tracer.spanBuilder("earlier").setParent(parent).setStartTimestamp(base + ms(10), TimeUnit.NANOSECONDS).startSpan()
            .end(base + ms(30), TimeUnit.NANOSECONDS)
        TraceSummary summary = inspector.traces()[0]

        then: 'the trace runs from the start of the new root to the end of the retained child'
        summary.name() == "earlier"
        inspector.trace(summary.traceId()).get().spans()*.name() as Set == ["earlier", "child"] as Set
        summary.durationNanos() == ms(30)
    }

    private static long ms(long millis) {
        TimeUnit.MILLISECONDS.toNanos(millis)
    }

    void "a dropped error span marks the trace as failed"() {
        given:
        start('tracing.opentelemetry.inspector.max-spans-per-trace': 1)

        when:
        Span root = tracer.spanBuilder("root").startSpan()
        root.end()
        tracer.spanBuilder("child").setParent(Context.root().with(root)).startSpan()
            .setStatus(StatusCode.ERROR)
            .end()
        TraceSummary summary = inspector.traces()[0]

        then:
        summary.spanCount() == 1
        summary.droppedSpanCount() == 1
        summary.error()
        inspector.traces(TraceQuery.builder().errorsOnly(true).build())*.traceId() == [root.spanContext.traceId]
    }

    void "array attribute values, names and keys are bounded"() {
        given:
        String longName = "n" * 5000
        start('tracing.opentelemetry.inspector.max-attribute-array-length': 3, 'otel.service.name': longName)
        Tracer longScopeTracer = context.getBean(OpenTelemetry).getTracer(longName)
        List<String> texts = (1..1000).collect { "text-$it".toString() }
        List<Long> numbers = (1L..1000L).toList()
        String longKey = "k" * 5000

        when:
        Span root = longScopeTracer.spanBuilder(longName)
            .setAttribute(AttributeKey.stringArrayKey("texts"), texts)
            .setAttribute(AttributeKey.longArrayKey("numbers"), numbers)
            .setAttribute(longKey, "v")
            .startSpan()
        root.addEvent(longName, Attributes.of(AttributeKey.stringArrayKey("texts"), texts))
        root.end()
        InspectedSpan span = inspector.trace(root.spanContext.traceId).get().spans()[0]

        then:
        span.attributes() == [texts: ["text-1", "text-2", "text-3"], numbers: [1L, 2L, 3L], ("k" * 1024): "v"]
        span.instrumentationScope().length() == 1024
        inspector.traces()[0].serviceName().length() == 1024
        span.events()[0].attributes() == [texts: ["text-1", "text-2", "text-3"]]
        span.name().length() == 1024
        span.events()[0].name().length() == 1024
    }

    void "string attribute values are truncated"() {
        given:
        start('tracing.opentelemetry.inspector.max-attribute-length': 5)

        when:
        Span root = tracer.spanBuilder("root")
            .setAttribute("text", "0123456789")
            .setAttribute("short", "abc")
            .setAttribute("number", 1234567890L)
            .setAttribute("flag", true)
            .setAttribute(AttributeKey.stringArrayKey("texts"), ["0123456789", "ab"])
            .startSpan()
        root.addEvent("event", Attributes.of(AttributeKey.stringKey("detail"), "abcdefgh"))
        root.recordException(new IllegalStateException("a long exception message"))
        root.setStatus(StatusCode.ERROR, "failed badly")
        root.end()
        InspectedSpan span = inspector.trace(root.spanContext.traceId).get().spans()[0]

        then:
        span.attributes() == [text: "01234", short: "abc", number: 1234567890L, flag: true, texts: ["01234", "ab"]]
        span.events()*.name() == ["event", "exception"]
        span.events()[0].attributes() == [detail: "abcde"]
        span.events()[1].attributes()["exception.type"] == "java."
        span.events()[1].attributes()["exception.message"] == "a lon"
        span.events()[1].attributes()["exception.stacktrace"] == "java."
        span.status() == "ERROR"
        span.statusDescription() == "faile"
        inspector.traces()[0].error()
    }

    void "complex attribute values are kept as truncated strings"() {
        given:
        start('tracing.opentelemetry.inspector.max-attribute-length': 5)

        when:
        Span root = tracer.spanBuilder("root").startSpan()
        root.setAttribute(AttributeKey.valueKey("payload"), Value.of("0123456789"))
        root.setAttribute(AttributeKey.valueKey("bytes"), Value.of([1, 2, 3, 4, 5, 6, 7, 8] as byte[]))
        root.end()
        Map<String, Object> attributes = inspector.trace(root.spanContext.traceId).get().spans()[0].attributes()

        then:
        attributes.payload == "01234"
        attributes.bytes instanceof String
        (attributes.bytes as String).length() == 5
    }

    void "complex attribute values that fit are rendered as Value.asString renders them: #description"() {
        given:
        start('tracing.opentelemetry.inspector.max-attribute-length': 4096)

        when:
        Span root = tracer.spanBuilder("root").startSpan()
        root.setAttribute(AttributeKey.valueKey("value"), value)
        root.end()
        def rendered = inspector.trace(root.spanContext.traceId).get().spans()[0].attributes().value

        then:
        rendered == value.asString()
        rendered == expected

        where:
        description                        | value                                                                         | expected
        'a top-level empty value'          | Value.empty()                                                                 | ''
        'a nested empty value'             | Value.of(Value.empty())                                                       | '[null]'
        'an array of one empty byte value' | Value.of(Value.of(new byte[0]))                                               | '[""]'
        'nested bytes'                     | Value.of(Value.of([1, 2, 3] as byte[]))                                       | '["AQID"]'
        'top-level bytes'                  | Value.of([1, 2, 3] as byte[])                                                 | 'AQID'
        'nested doubles'                   | Value.of(Value.of(Double.NaN), Value.of(Double.POSITIVE_INFINITY), Value.of(Double.NEGATIVE_INFINITY), Value.of(1.5d), Value.of(1.0d)) | '["NaN","Infinity","-Infinity",1.5,1.0]'
        'a top-level non-finite double'    | Value.of(Double.NaN)                                                          | 'NaN'
        'a newline in a key and a value'   | Value.of(KeyValue.of("k\n", Value.of("a\nb")))                              | '{"k\\n":"a\\nb"}'
        'control characters and quotes'    | Value.of(Value.of('q"b\\s\t\r\b\f\u0001\u001f/'))                       | '["q\\"b\\\\s\\t\\r\\b\\f\\u0001\\u001f/"]'
        'nested arrays and maps'           | Value.of(Value.of(Value.of(1L)), Value.of(KeyValue.of("a", Value.of(Value.of("x"))), KeyValue.of("b", Value.of(true)))) | '[[1],{"a":["x"],"b":true}]'
    }

    void "large and deeply nested complex attribute values are rendered within the limit"() {
        given:
        start('tracing.opentelemetry.inspector.max-attribute-length': 40)
        Value<?> nested = Value.of(1L)
        100.times { nested = Value.of([nested]) }
        Map<String, Value<?>> map = (0..<10000).collectEntries { ["k$it".toString(), Value.of(it as long)] }

        when:
        Span root = tracer.spanBuilder("root").startSpan()
        root.setAttribute(AttributeKey.valueKey("bytes"), Value.of(new byte[1_000_000]))
        root.setAttribute(AttributeKey.valueKey("nested"), nested)
        root.setAttribute(AttributeKey.valueKey("map"), Value.of(map))
        root.setAttribute(AttributeKey.valueKey("quoted"), Value.of([Value.of('a"b'), Value.of(true)]))
        root.end()
        Map<String, Object> attributes = inspector.trace(root.spanContext.traceId).get().spans()[0].attributes()

        then:
        attributes.bytes == "A" * 40
        attributes.nested == "[[[[[[[[...]]]]]]]]"
        (attributes.map as String).length() == 40
        (attributes.map as String).startsWith('{"k0":0,"k1":1,')
        attributes.quoted == '["a\\"b",true]'
    }

    void "a query with extreme bounds does not overflow"() {
        given:
        start()
        httpTrace("GET /hello", "/hello", 200, Instant.now().minusSeconds(10), Duration.ofMillis(5), false)

        expect:
        inspector.traces(TraceQuery.builder().minDuration(Duration.ofDays(110000)).build()).isEmpty()
        inspector.traces(TraceQuery.builder().since(Instant.parse("2500-01-01T00:00:00Z")).build()).isEmpty()
        inspector.traces(TraceQuery.builder().since(Instant.parse("1500-01-01T00:00:00Z")).build())*.name() == ["GET /hello"]
    }

    void "links are recorded"() {
        given:
        start()
        Span linked = tracer.spanBuilder("linked").startSpan()
        linked.end()

        when:
        Span span = tracer.spanBuilder("consumer")
            .addLink(linked.spanContext, Attributes.of(AttributeKey.stringKey("reason"), "batch"))
            .startSpan()
        span.end()
        List<InspectedSpan.Link> links = inspector.trace(span.spanContext.traceId).get().spans()[0].links()

        then:
        links.size() == 1
        links[0].traceId() == linked.spanContext.traceId
        links[0].spanId() == linked.spanContext.spanId
        links[0].attributes() == [reason: "batch"]
    }

    void "traces are filtered by the query"() {
        given:
        start()
        Instant now = Instant.now()
        httpTrace("GET /hello", "/hello", 200, now.minusSeconds(60), Duration.ofMillis(5), false)
        httpTrace("GET /slow/{id}", "/slow/{id}", 200, now.minusSeconds(30), Duration.ofMillis(500), false)
        httpTrace("POST /fail", "/fail", 500, now.minusSeconds(10), Duration.ofMillis(20), true)

        expect:
        inspector.traces()*.name() == ["POST /fail", "GET /slow/{id}", "GET /hello"]
        inspector.traces(TraceQuery.builder().name("SLOW").build())*.name() == ["GET /slow/{id}"]
        inspector.traces(TraceQuery.builder().httpStatus(200).build())*.name() == ["GET /slow/{id}", "GET /hello"]
        inspector.traces(TraceQuery.builder().errorsOnly(true).build())*.name() == ["POST /fail"]
        inspector.traces(TraceQuery.builder().minDuration(Duration.ofMillis(100)).build())*.name() == ["GET /slow/{id}"]
        inspector.traces(TraceQuery.builder().since(now.minusSeconds(40)).build())*.name() == ["POST /fail", "GET /slow/{id}"]
        inspector.traces(TraceQuery.builder().limit(2).build())*.name() == ["POST /fail", "GET /slow/{id}"]
        inspector.traces(TraceQuery.builder().httpStatus(200).limit(1).build())*.name() == ["GET /slow/{id}"]

        and:
        with(inspector.traces(TraceQuery.builder().name("fail").build())[0]) {
            httpMethod() == "POST"
            httpRoute() == "/fail"
            httpStatus() == 500
            durationNanos() == Duration.ofMillis(20).toNanos()
            startEpochNanos() == TimeUnit.SECONDS.toNanos(now.minusSeconds(10).epochSecond) + now.nano
            error()
        }
    }

    void "clear discards all traces"() {
        given:
        start()
        tracer.spanBuilder("one").startSpan().end()
        Span root = tracer.spanBuilder("pending").startSpan()
        tracer.spanBuilder("child").setParent(Context.root().with(root)).startSpan().end()

        when:
        inspector.clear()
        root.end()

        then:
        inspector.traces()*.name() == ["pending"]
        inspector.traces()[0].spanCount() == 1
    }

    void "the name query searches the #field"() {
        given:
        start()
        Instant now = Instant.now()
        httpTrace("checkout", "/orders/{id}", 200, now.minusSeconds(20), Duration.ofMillis(5), false, "/orders/42")
        httpTrace("GET /hello", "/hello", 200, now.minusSeconds(10), Duration.ofMillis(5), false)

        expect: 'each search term matches only one of the three fields'
        inspector.traces(TraceQuery.builder().name(term).build())*.name() == ["checkout"]

        where:
        term       | field
        "CHECKOUT" | "root span name"
        "{ID}"     | "http.route"
        "42"       | "url.path"
    }

    private void httpTrace(String name, String route, int status, Instant start, Duration duration, boolean error,
                           String path = route) {
        Span span = tracer.spanBuilder(name)
            .setSpanKind(SpanKind.SERVER)
            .setStartTimestamp(start)
            .setAttribute("http.request.method", name.split(" ")[0])
            .setAttribute("http.route", route)
            .setAttribute("url.path", path)
            .setAttribute("http.response.status_code", (long) status)
            .startSpan()
        if (error) {
            span.setStatus(StatusCode.ERROR)
        }
        span.end(start.plus(duration))
    }
}
