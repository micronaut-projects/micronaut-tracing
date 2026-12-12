package io.micronaut.tracing.opentelemetry.instrument.http

import io.micronaut.context.BeanContext
import io.micronaut.tracing.opentelemetry.instrument.http.server.MicronautHttpServerTelemetryFactory
import io.micronaut.tracing.opentelemetry.instrument.util.DefaultOperationMetrics
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.metrics.Meter
import io.opentelemetry.api.metrics.MeterBuilder
import io.opentelemetry.api.metrics.MeterProvider
import io.opentelemetry.instrumentation.api.instrumenter.Instrumenter
import io.opentelemetry.instrumentation.api.semconv.http.HttpServerMetrics
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.metrics.SdkMeterProvider
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader
import spock.lang.AutoCleanup
import spock.lang.Specification

/**
 * The default HTTP metrics are enabled according to the configuration and the meter provider.
 */
class HttpMetricsSupportSpec extends Specification {

    @AutoCleanup
    OpenTelemetrySdk recording = OpenTelemetrySdk.builder()
        .setMeterProvider(SdkMeterProvider.builder().registerMetricReader(InMemoryMetricReader.create()).build())
        .build()

    void 'the default metrics are enabled, also when the Micrometer web metrics filter times the requests too'() {
        given:
        BeanContext beanContext = Mock()
        beanContext.getClassLoader() >> getClass().classLoader

        when:
        def metrics = defaultMetrics(recording, beanContext)

        then:
        1 * beanContext.containsBean(String) >> true
        metrics.enabled
    }

    void 'a failing lookup of the Micrometer web metrics filter is ignored'() {
        given:
        BeanContext beanContext = Mock()
        beanContext.getClassLoader() >> getClass().classLoader
        beanContext.containsBean(String) >> { throw new NoClassDefFoundError('missing') }

        expect:
        defaultMetrics(recording, beanContext).enabled
    }

    void 'the default metrics are disabled when the meter provider does not record'() {
        given:
        BeanContext beanContext = Mock()

        expect:
        !defaultMetrics(OpenTelemetry.noop(), beanContext).enabled
        !DefaultOperationMetrics.recordsMetrics(OpenTelemetry.noop(), 'test')
        DefaultOperationMetrics.recordsMetrics(recording, 'test')
    }

    void 'a no-op meter wrapped by a bridge, as by the Java agent, does not record'() {
        given:
        OpenTelemetry wrapped = Stub() {
            getMeterProvider() >> new WrappingMeterProvider(MeterProvider.noop())
        }
        OpenTelemetry wrappedRecording = Stub() {
            getMeterProvider() >> new WrappingMeterProvider(recording.meterProvider)
        }
        BeanContext beanContext = Stub() {
            getClassLoader() >> HttpMetricsSupportSpec.classLoader
        }

        expect:
        !DefaultOperationMetrics.recordsMetrics(wrapped, 'test')
        !defaultMetrics(wrapped, Mock(BeanContext)).enabled
        DefaultOperationMetrics.recordsMetrics(wrappedRecording, 'test')
        defaultMetrics(wrappedRecording, beanContext).enabled
    }

    void 'explicitly enabled metrics that are not recorded do not warn about the Micrometer web metrics'() {
        given:
        BeanContext beanContext = Mock()

        when:
        def metrics = HttpMetricsSupport.defaultMetrics(HttpServerMetrics.get(), true, OpenTelemetry.noop(), 'test',
            beanContext, new HttpMetricsSupport.Side('server', String.name, 'http.server.request.duration', 'Duration of HTTP server requests.'))

        then:
        metrics.enabled
        0 * beanContext.containsBean(_)
    }

    void 'explicitly disabled metrics do not probe the meter provider'() {
        given:
        OpenTelemetry openTelemetry = Mock()
        BeanContext beanContext = Mock()

        when:
        def metrics = HttpMetricsSupport.defaultMetrics(HttpServerMetrics.get(), false, openTelemetry, 'test',
            beanContext, HttpMetricsSupport.Side.SERVER)

        then:
        !metrics.enabled
        0 * openTelemetry._
        0 * beanContext._
    }

    void 'explicitly enabled metrics that are recorded check the Micrometer web metrics'() {
        given:
        BeanContext beanContext = Mock()
        beanContext.getClassLoader() >> getClass().classLoader

        when:
        def metrics = HttpMetricsSupport.defaultMetrics(HttpServerMetrics.get(), true, recording, 'test',
            beanContext, new HttpMetricsSupport.Side('server', String.name, 'http.server.request.duration', 'Duration of HTTP server requests.'))

        then:
        metrics.enabled
        1 * beanContext.containsBean(String) >> true
    }

    void 'the deprecated server instrumenter factory method adds the metrics only when they are recorded'() {
        given:
        def factory = new MicronautHttpServerTelemetryFactory()

        expect:
        metricsListeners(factory.instrumenter(recording, [])) == [HttpServerMetrics]
        metricsListeners(factory.instrumenter(OpenTelemetry.noop(), [])).empty
    }

    private static DefaultOperationMetrics defaultMetrics(OpenTelemetry openTelemetry, BeanContext beanContext) {
        // String stands in for the micronaut-micrometer web metrics filter class
        HttpMetricsSupport.defaultMetrics(HttpServerMetrics.get(), null, openTelemetry, 'test', beanContext,
            new HttpMetricsSupport.Side('server', String.name, 'http.server.request.duration', 'Duration of HTTP server requests.'))
    }

    /**
     * Wraps every meter in another class, as the API bridge of the OpenTelemetry Java agent does.
     */
    static class WrappingMeterProvider implements MeterProvider {
        private final MeterProvider delegate

        WrappingMeterProvider(MeterProvider delegate) {
            this.delegate = delegate
        }

        @Override
        MeterBuilder meterBuilder(String instrumentationScopeName) {
            delegate.meterBuilder(instrumentationScopeName)
        }

        @Override
        Meter get(String instrumentationScopeName) {
            new WrappedMeter(delegate.get(instrumentationScopeName))
        }
    }

    static class WrappedMeter implements Meter {
        @Delegate
        private final Meter delegate

        WrappedMeter(Meter delegate) {
            this.delegate = delegate
        }
    }

    private static List<Class<?>> metricsListeners(Instrumenter<?, ?> instrumenter) {
        def field = Instrumenter.getDeclaredField('operationListeners')
        field.accessible = true
        (field.get(instrumenter) as List).findAll { it instanceof HttpServerMetrics }*.getClass()
    }
}
