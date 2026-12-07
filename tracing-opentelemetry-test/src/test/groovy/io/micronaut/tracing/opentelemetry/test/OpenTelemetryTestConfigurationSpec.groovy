package io.micronaut.tracing.opentelemetry.test

import io.micronaut.context.ApplicationContext
import spock.lang.AutoCleanup
import spock.lang.Specification

class OpenTelemetryTestConfigurationSpec extends Specification {

    @AutoCleanup
    ApplicationContext context

    void "the configuration has the defaults of the conditions of the test beans"() {
        when:
        context = ApplicationContext.run()
        OpenTelemetryTestConfiguration configuration = context.getBean(OpenTelemetryTestConfiguration)

        then:
        configuration.enabled
        configuration.resetBeforeEach
        configuration.metrics.enabled
    }

    void "the configuration binds the properties that the test beans are conditional on"() {
        when:
        context = ApplicationContext.run([
            (OpenTelemetryTestFactory.ENABLED)        : true,
            (OpenTelemetryTestFactory.RESET_BEFORE_EACH): false,
            (OpenTelemetryTestFactory.METRICS_ENABLED): false
        ])
        OpenTelemetryTestConfiguration configuration = context.getBean(OpenTelemetryTestConfiguration)

        then:
        configuration.enabled
        !configuration.resetBeforeEach
        !configuration.metrics.enabled
    }

    void "the configuration is absent when the test support is disabled"() {
        when:
        context = ApplicationContext.run([(OpenTelemetryTestFactory.ENABLED): false])

        then:
        !context.containsBean(OpenTelemetryTestConfiguration)
        !context.containsBean(TestSpans)
    }

    void "the setters update the settings"() {
        given:
        OpenTelemetryTestConfiguration configuration = new OpenTelemetryTestConfiguration()
        OpenTelemetryTestConfiguration.Metrics metrics = new OpenTelemetryTestConfiguration.Metrics()

        when:
        configuration.enabled = false
        configuration.resetBeforeEach = false
        metrics.enabled = false
        configuration.metrics = metrics

        then:
        !configuration.enabled
        !configuration.resetBeforeEach
        configuration.metrics.is(metrics)
        !configuration.metrics.enabled

        when: 'null metrics settings fall back to the defaults'
        configuration.metrics = null

        then:
        configuration.metrics.enabled
    }
}
