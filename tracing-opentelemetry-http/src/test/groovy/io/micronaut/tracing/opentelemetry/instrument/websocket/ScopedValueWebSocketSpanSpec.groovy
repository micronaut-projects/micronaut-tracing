package io.micronaut.tracing.opentelemetry.instrument.websocket

import io.micronaut.core.propagation.PropagatedContextConfiguration

/**
 * Runs the {@link WebSocketSpanSpec} with {@code micronaut.propagation: scoped-value}, where scopes opened with
 * {@code PropagatedContext.propagate()} are not supported, so the handler span must be brought into scope with the
 * callback form.
 */
class ScopedValueWebSocketSpanSpec extends WebSocketSpanSpec {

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
