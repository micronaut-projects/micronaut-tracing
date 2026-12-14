package io.micronaut.tracing.opentelemetry.test

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test

class OpenTelemetryTestConfigurationNullabilityTest {

    @Test
    fun `null metrics settings restore the defaults from Kotlin`() {
        val config = OpenTelemetryTestConfiguration()
        val metrics = OpenTelemetryTestConfiguration.Metrics()
        metrics.isEnabled = false
        config.setMetrics(metrics)
        Assertions.assertFalse(config.metrics.isEnabled)

        config.setMetrics(null)

        Assertions.assertTrue(config.metrics.isEnabled)
    }
}
