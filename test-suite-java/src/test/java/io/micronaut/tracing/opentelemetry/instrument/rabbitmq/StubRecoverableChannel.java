package io.micronaut.tracing.opentelemetry.instrument.rabbitmq;

import com.rabbitmq.client.RecoverableChannel;
import com.rabbitmq.client.RecoveryListener;

class StubRecoverableChannel extends StubChannel implements RecoverableChannel {

    @Override
    public void addRecoveryListener(RecoveryListener listener) {
    }

    @Override
    public void removeRecoveryListener(RecoveryListener listener) {
    }
}
