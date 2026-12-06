package io.micronaut.tracing.opentelemetry.log

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Requires
import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.core.reflect.ClassUtils
import io.micronaut.tracing.opentelemetry.OpenTelemetryBuilderCustomizer
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext
import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.Tracer
import io.opentelemetry.context.Context
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import jakarta.inject.Singleton
import org.slf4j.MDC
import spock.lang.AutoCleanup
import spock.lang.Specification

/**
 * With the OpenTelemetry Logback MDC appender on the classpath, the Micronaut MDC correlation backs off unless it
 * is enabled explicitly.
 */
class LogbackMdcAppenderSpec extends Specification {

    static final String SPEC_NAME = 'LogbackMdcAppenderSpec'

    @AutoCleanup
    ApplicationContext context

    void cleanup() {
        MDC.clear()
    }

    void 'the OpenTelemetry Logback MDC appender is on the classpath'() {
        expect:
        ClassUtils.isPresent(OpenTelemetryMdcInstaller.LOGBACK_MDC_APPENDER, getClass().classLoader)
    }

    void 'the MDC correlation backs off when it is not configured'() {
        given:
        start()

        when:
        Map<String, String> mdc = inSpan()

        then:
        MdcTraceCorrelation.current() == null
        mdc.trace_id == null
        mdc.span_id == null
    }

    void 'the MDC correlation is enabled explicitly'() {
        given:
        start('tracing.opentelemetry.logging.mdc.enabled': true)

        when:
        Span span = context.getBean(Tracer).spanBuilder('outer').startSpan()
        Map<String, String> mdc = inSpan(span)
        span.end()

        then:
        MdcTraceCorrelation.current() != null
        mdc.trace_id == span.spanContext.traceId
        mdc.span_id == span.spanContext.spanId
        MDC.get('trace_id') == null
    }

    private void start(Map<String, Object> properties = [:]) {
        context = ApplicationContext.run([
            'spec.name'            : SPEC_NAME,
            'otel.traces.exporter' : 'none',
            'otel.metrics.exporter': 'none',
            'otel.logs.exporter'   : 'none',
            'otel.register.global' : false
        ] + properties)
    }

    private Map<String, String> inSpan(Span span = null) {
        Span started = span ?: context.getBean(Tracer).spanBuilder('span').startSpan()
        try (PropagatedContext.Scope ignored = PropagatedContext.getOrEmpty()
            .plus(new OpenTelemetryPropagationContext(Context.root().with(started))).propagate()) {
            Map<String, String> mdc = MDC.copyOfContextMap
            return mdc == null ? [:] : new LinkedHashMap<>(mdc)
        } finally {
            if (span == null) {
                started.end()
            }
        }
    }

    // OpenTelemetry SDK 1.67 hands out a no-op tracer when no span processor is registered,
    // and the spans need a valid span context to be correlated
    @Factory
    @Requires(property = 'spec.name', value = SPEC_NAME)
    static class SpanProcessorFactory {

        @Singleton
        OpenTelemetryBuilderCustomizer spanProcessorCustomizer() {
            return (builder) -> builder.addTracerProviderCustomizer((tracerProviderBuilder, ignored) ->
                tracerProviderBuilder.addSpanProcessor(SimpleSpanProcessor.create(InMemorySpanExporter.create())))
        }
    }
}
