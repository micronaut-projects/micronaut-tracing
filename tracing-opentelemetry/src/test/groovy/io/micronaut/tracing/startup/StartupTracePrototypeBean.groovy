package io.micronaut.tracing.startup

import io.micronaut.context.annotation.Prototype
import io.micronaut.context.annotation.Requires

/**
 * A bean outside of the {@code io.micronaut.tracing.opentelemetry} package, so that it exists when OpenTelemetry is
 * disabled.
 */
@Requires(property = 'spec.name', value = 'StartupTraceSpec')
@Prototype
class StartupTracePrototypeBean {
}
