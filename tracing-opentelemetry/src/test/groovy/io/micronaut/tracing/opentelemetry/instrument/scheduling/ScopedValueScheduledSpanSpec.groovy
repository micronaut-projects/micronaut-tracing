package io.micronaut.tracing.opentelemetry.instrument.scheduling

import io.micronaut.core.propagation.PropagatedContextConfiguration

/**
 * Runs the {@link ScheduledSpanSpec} with {@code micronaut.propagation: scoped-value}, where scopes opened with
 * {@code PropagatedContext.propagate()} are not supported, so the run span must be brought into scope with the
 * callback form.
 */
class ScopedValueScheduledSpanSpec extends ScheduledSpanSpec {

    @Override
    Map<String, Object> configuration() {
        super.configuration() + ['micronaut.propagation': 'scoped-value']
    }

    void 'the scoped-value propagation mode is active'() {
        given:
        start()

        expect:
        PropagatedContextConfiguration.get() == PropagatedContextConfiguration.Mode.SCOPED_VALUE
    }
}
