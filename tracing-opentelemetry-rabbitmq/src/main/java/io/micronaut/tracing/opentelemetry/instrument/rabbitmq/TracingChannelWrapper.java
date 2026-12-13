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
package io.micronaut.tracing.opentelemetry.instrument.rabbitmq;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.BuiltinExchangeType;
import com.rabbitmq.client.CancelCallback;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Command;
import com.rabbitmq.client.ConfirmCallback;
import com.rabbitmq.client.ConfirmListener;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.Consumer;
import com.rabbitmq.client.ConsumerShutdownSignalCallback;
import com.rabbitmq.client.DeliverCallback;
import com.rabbitmq.client.GetResponse;
import com.rabbitmq.client.Method;
import com.rabbitmq.client.ReturnCallback;
import com.rabbitmq.client.ReturnListener;
import com.rabbitmq.client.ShutdownListener;
import com.rabbitmq.client.ShutdownSignalException;
import com.rabbitmq.client.WriteListener;
import io.micronaut.core.annotation.Internal;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;

/**
 * Tracing wrapper for a {@link Channel}: a plain class rather than a dynamic proxy, so that it works in a GraalVM
 * native executable without proxy registrations. It wraps the {@link Consumer} of every {@code basicConsume}
 * call, except for the direct reply-to queue, whose RPC replies are covered by the producer span.
 *
 * <p>The delegating methods are generated from the {@link Channel} interface of amqp-client 5.34.0.</p>
 *
 * @since 8.4.0
 */
@Internal
class TracingChannelWrapper implements Channel, RabbitMQTelemetry.TracingChannel {

    final Channel delegate;
    private final RabbitMQTelemetry telemetry;

    TracingChannelWrapper(Channel delegate, RabbitMQTelemetry telemetry) {
        this.delegate = delegate;
        this.telemetry = telemetry;
    }

    @Override
    public Channel getDelegate() {
        return delegate;
    }

    @Override
    public String toString() {
        return "TracingChannel(" + delegate + ")";
    }

    private Consumer consumer(String queue, Consumer consumer) {
        if (RabbitMQTelemetry.DIRECT_REPLY_TO.equals(queue) || consumer == null) {
            return consumer;
        }
        return telemetry.wrap(consumer);
    }

    @Override
    public void abort() throws IOException {
        delegate.abort();
    }

    @Override
    public void abort(int arg0, String arg1) throws IOException {
        delegate.abort(arg0, arg1);
    }

    @Override
    public void addConfirmListener(ConfirmListener arg0) {
        delegate.addConfirmListener(arg0);
    }

    @Override
    public ConfirmListener addConfirmListener(ConfirmCallback arg0, ConfirmCallback arg1) {
        return delegate.addConfirmListener(arg0, arg1);
    }

    @Override
    public ReturnListener addReturnListener(ReturnCallback arg0) {
        return delegate.addReturnListener(arg0);
    }

    @Override
    public void addReturnListener(ReturnListener arg0) {
        delegate.addReturnListener(arg0);
    }

    @Override
    public void addShutdownListener(ShutdownListener arg0) {
        delegate.addShutdownListener(arg0);
    }

    @Override
    public CompletableFuture<Command> asyncCompletableRpc(Method arg0) throws IOException {
        return delegate.asyncCompletableRpc(arg0);
    }

    @Override
    public void asyncRpc(Method arg0) throws IOException {
        delegate.asyncRpc(arg0);
    }

    @Override
    public void basicAck(long arg0, boolean arg1) throws IOException {
        delegate.basicAck(arg0, arg1);
    }

    @Override
    public void basicCancel(String arg0) throws IOException {
        delegate.basicCancel(arg0);
    }

    @Override
    public String basicConsume(String arg0, Consumer arg1) throws IOException {
        return delegate.basicConsume(arg0, consumer(arg0, arg1));
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, Consumer arg2) throws IOException {
        return delegate.basicConsume(arg0, arg1, consumer(arg0, arg2));
    }

    @Override
    public String basicConsume(String arg0, DeliverCallback arg1, CancelCallback arg2) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2);
    }

    @Override
    public String basicConsume(String arg0, DeliverCallback arg1, ConsumerShutdownSignalCallback arg2) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2);
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, String arg2, Consumer arg3) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2, consumer(arg0, arg3));
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, DeliverCallback arg2, CancelCallback arg3) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2, arg3);
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, DeliverCallback arg2, ConsumerShutdownSignalCallback arg3) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2, arg3);
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, Map<String, Object> arg2, Consumer arg3) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2, consumer(arg0, arg3));
    }

    @Override
    public String basicConsume(String arg0, DeliverCallback arg1, CancelCallback arg2, ConsumerShutdownSignalCallback arg3) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2, arg3);
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, String arg2, DeliverCallback arg3, CancelCallback arg4) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2, arg3, arg4);
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, String arg2, DeliverCallback arg3, ConsumerShutdownSignalCallback arg4) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2, arg3, arg4);
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, DeliverCallback arg2, CancelCallback arg3, ConsumerShutdownSignalCallback arg4) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2, arg3, arg4);
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, Map<String, Object> arg2, DeliverCallback arg3, CancelCallback arg4) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2, arg3, arg4);
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, Map<String, Object> arg2, DeliverCallback arg3, ConsumerShutdownSignalCallback arg4) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2, arg3, arg4);
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, String arg2, DeliverCallback arg3, CancelCallback arg4, ConsumerShutdownSignalCallback arg5) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2, arg3, arg4, arg5);
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, Map<String, Object> arg2, DeliverCallback arg3, CancelCallback arg4, ConsumerShutdownSignalCallback arg5) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2, arg3, arg4, arg5);
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, String arg2, boolean arg3, boolean arg4, Map<String, Object> arg5, Consumer arg6) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2, arg3, arg4, arg5, consumer(arg0, arg6));
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, String arg2, boolean arg3, boolean arg4, Map<String, Object> arg5, DeliverCallback arg6, CancelCallback arg7) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2, arg3, arg4, arg5, arg6, arg7);
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, String arg2, boolean arg3, boolean arg4, Map<String, Object> arg5, DeliverCallback arg6, ConsumerShutdownSignalCallback arg7) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2, arg3, arg4, arg5, arg6, arg7);
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, String arg2, boolean arg3, boolean arg4, Map<String, Object> arg5, DeliverCallback arg6, CancelCallback arg7, ConsumerShutdownSignalCallback arg8) throws IOException {
        return delegate.basicConsume(arg0, arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8);
    }

    @Override
    public GetResponse basicGet(String arg0, boolean arg1) throws IOException {
        return delegate.basicGet(arg0, arg1);
    }

    @Override
    public void basicNack(long arg0, boolean arg1, boolean arg2) throws IOException {
        delegate.basicNack(arg0, arg1, arg2);
    }

    @Override
    public void basicPublish(String arg0, String arg1, AMQP.BasicProperties arg2, byte[] arg3) throws IOException {
        delegate.basicPublish(arg0, arg1, arg2, arg3);
    }

    @Override
    public void basicPublish(String arg0, String arg1, boolean arg2, AMQP.BasicProperties arg3, byte[] arg4) throws IOException {
        delegate.basicPublish(arg0, arg1, arg2, arg3, arg4);
    }

    @Override
    public void basicPublish(String arg0, String arg1, boolean arg2, boolean arg3, AMQP.BasicProperties arg4, byte[] arg5) throws IOException {
        delegate.basicPublish(arg0, arg1, arg2, arg3, arg4, arg5);
    }

    @Override
    public void basicPublish(String arg0, String arg1, boolean arg2, boolean arg3, AMQP.BasicProperties arg4, ByteBuffer arg5, WriteListener arg6) throws IOException {
        delegate.basicPublish(arg0, arg1, arg2, arg3, arg4, arg5, arg6);
    }

    @Override
    public void basicQos(int arg0) throws IOException {
        delegate.basicQos(arg0);
    }

    @Override
    public void basicQos(int arg0, boolean arg1) throws IOException {
        delegate.basicQos(arg0, arg1);
    }

    @Override
    public void basicQos(int arg0, int arg1, boolean arg2) throws IOException {
        delegate.basicQos(arg0, arg1, arg2);
    }

    @Override
    public AMQP.Basic.RecoverOk basicRecover() throws IOException {
        return delegate.basicRecover();
    }

    @Override
    public AMQP.Basic.RecoverOk basicRecover(boolean arg0) throws IOException {
        return delegate.basicRecover(arg0);
    }

    @Override
    public void basicReject(long arg0, boolean arg1) throws IOException {
        delegate.basicReject(arg0, arg1);
    }

    @Override
    public void clearConfirmListeners() {
        delegate.clearConfirmListeners();
    }

    @Override
    public void clearReturnListeners() {
        delegate.clearReturnListeners();
    }

    @Override
    public void close() throws IOException, TimeoutException {
        delegate.close();
    }

    @Override
    public void close(int arg0, String arg1) throws IOException, TimeoutException {
        delegate.close(arg0, arg1);
    }

    @Override
    public AMQP.Confirm.SelectOk confirmSelect() throws IOException {
        return delegate.confirmSelect();
    }

    @Override
    public long consumerCount(String arg0) throws IOException {
        return delegate.consumerCount(arg0);
    }

    @Override
    public AMQP.Exchange.BindOk exchangeBind(String arg0, String arg1, String arg2) throws IOException {
        return delegate.exchangeBind(arg0, arg1, arg2);
    }

    @Override
    public AMQP.Exchange.BindOk exchangeBind(String arg0, String arg1, String arg2, Map<String, Object> arg3) throws IOException {
        return delegate.exchangeBind(arg0, arg1, arg2, arg3);
    }

    @Override
    public void exchangeBindNoWait(String arg0, String arg1, String arg2, Map<String, Object> arg3) throws IOException {
        delegate.exchangeBindNoWait(arg0, arg1, arg2, arg3);
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclare(String arg0, BuiltinExchangeType arg1) throws IOException {
        return delegate.exchangeDeclare(arg0, arg1);
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclare(String arg0, String arg1) throws IOException {
        return delegate.exchangeDeclare(arg0, arg1);
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclare(String arg0, BuiltinExchangeType arg1, boolean arg2) throws IOException {
        return delegate.exchangeDeclare(arg0, arg1, arg2);
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclare(String arg0, String arg1, boolean arg2) throws IOException {
        return delegate.exchangeDeclare(arg0, arg1, arg2);
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclare(String arg0, BuiltinExchangeType arg1, boolean arg2, boolean arg3, Map<String, Object> arg4) throws IOException {
        return delegate.exchangeDeclare(arg0, arg1, arg2, arg3, arg4);
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclare(String arg0, String arg1, boolean arg2, boolean arg3, Map<String, Object> arg4) throws IOException {
        return delegate.exchangeDeclare(arg0, arg1, arg2, arg3, arg4);
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclare(String arg0, BuiltinExchangeType arg1, boolean arg2, boolean arg3, boolean arg4, Map<String, Object> arg5) throws IOException {
        return delegate.exchangeDeclare(arg0, arg1, arg2, arg3, arg4, arg5);
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclare(String arg0, String arg1, boolean arg2, boolean arg3, boolean arg4, Map<String, Object> arg5) throws IOException {
        return delegate.exchangeDeclare(arg0, arg1, arg2, arg3, arg4, arg5);
    }

    @Override
    public void exchangeDeclareNoWait(String arg0, BuiltinExchangeType arg1, boolean arg2, boolean arg3, boolean arg4, Map<String, Object> arg5) throws IOException {
        delegate.exchangeDeclareNoWait(arg0, arg1, arg2, arg3, arg4, arg5);
    }

    @Override
    public void exchangeDeclareNoWait(String arg0, String arg1, boolean arg2, boolean arg3, boolean arg4, Map<String, Object> arg5) throws IOException {
        delegate.exchangeDeclareNoWait(arg0, arg1, arg2, arg3, arg4, arg5);
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclarePassive(String arg0) throws IOException {
        return delegate.exchangeDeclarePassive(arg0);
    }

    @Override
    public AMQP.Exchange.DeleteOk exchangeDelete(String arg0) throws IOException {
        return delegate.exchangeDelete(arg0);
    }

    @Override
    public AMQP.Exchange.DeleteOk exchangeDelete(String arg0, boolean arg1) throws IOException {
        return delegate.exchangeDelete(arg0, arg1);
    }

    @Override
    public void exchangeDeleteNoWait(String arg0, boolean arg1) throws IOException {
        delegate.exchangeDeleteNoWait(arg0, arg1);
    }

    @Override
    public AMQP.Exchange.UnbindOk exchangeUnbind(String arg0, String arg1, String arg2) throws IOException {
        return delegate.exchangeUnbind(arg0, arg1, arg2);
    }

    @Override
    public AMQP.Exchange.UnbindOk exchangeUnbind(String arg0, String arg1, String arg2, Map<String, Object> arg3) throws IOException {
        return delegate.exchangeUnbind(arg0, arg1, arg2, arg3);
    }

    @Override
    public void exchangeUnbindNoWait(String arg0, String arg1, String arg2, Map<String, Object> arg3) throws IOException {
        delegate.exchangeUnbindNoWait(arg0, arg1, arg2, arg3);
    }

    @Override
    public int getChannelNumber() {
        return delegate.getChannelNumber();
    }

    @Override
    public ShutdownSignalException getCloseReason() {
        return delegate.getCloseReason();
    }

    @Override
    public Connection getConnection() {
        return delegate.getConnection();
    }

    @Override
    public Consumer getDefaultConsumer() {
        return delegate.getDefaultConsumer();
    }

    @Override
    public long getNextPublishSeqNo() {
        return delegate.getNextPublishSeqNo();
    }

    @Override
    public boolean isOpen() {
        return delegate.isOpen();
    }

    @Override
    public long messageCount(String arg0) throws IOException {
        return delegate.messageCount(arg0);
    }

    @Override
    public void notifyListeners() {
        delegate.notifyListeners();
    }

    @Override
    public AMQP.Queue.BindOk queueBind(String arg0, String arg1, String arg2) throws IOException {
        return delegate.queueBind(arg0, arg1, arg2);
    }

    @Override
    public AMQP.Queue.BindOk queueBind(String arg0, String arg1, String arg2, Map<String, Object> arg3) throws IOException {
        return delegate.queueBind(arg0, arg1, arg2, arg3);
    }

    @Override
    public void queueBindNoWait(String arg0, String arg1, String arg2, Map<String, Object> arg3) throws IOException {
        delegate.queueBindNoWait(arg0, arg1, arg2, arg3);
    }

    @Override
    public AMQP.Queue.DeclareOk queueDeclare() throws IOException {
        return delegate.queueDeclare();
    }

    @Override
    public AMQP.Queue.DeclareOk queueDeclare(String arg0, boolean arg1, boolean arg2, boolean arg3, Map<String, Object> arg4) throws IOException {
        return delegate.queueDeclare(arg0, arg1, arg2, arg3, arg4);
    }

    @Override
    public void queueDeclareNoWait(String arg0, boolean arg1, boolean arg2, boolean arg3, Map<String, Object> arg4) throws IOException {
        delegate.queueDeclareNoWait(arg0, arg1, arg2, arg3, arg4);
    }

    @Override
    public AMQP.Queue.DeclareOk queueDeclarePassive(String arg0) throws IOException {
        return delegate.queueDeclarePassive(arg0);
    }

    @Override
    public AMQP.Queue.DeleteOk queueDelete(String arg0) throws IOException {
        return delegate.queueDelete(arg0);
    }

    @Override
    public AMQP.Queue.DeleteOk queueDelete(String arg0, boolean arg1, boolean arg2) throws IOException {
        return delegate.queueDelete(arg0, arg1, arg2);
    }

    @Override
    public void queueDeleteNoWait(String arg0, boolean arg1, boolean arg2) throws IOException {
        delegate.queueDeleteNoWait(arg0, arg1, arg2);
    }

    @Override
    public AMQP.Queue.PurgeOk queuePurge(String arg0) throws IOException {
        return delegate.queuePurge(arg0);
    }

    @Override
    public AMQP.Queue.UnbindOk queueUnbind(String arg0, String arg1, String arg2) throws IOException {
        return delegate.queueUnbind(arg0, arg1, arg2);
    }

    @Override
    public AMQP.Queue.UnbindOk queueUnbind(String arg0, String arg1, String arg2, Map<String, Object> arg3) throws IOException {
        return delegate.queueUnbind(arg0, arg1, arg2, arg3);
    }

    @Override
    public boolean removeConfirmListener(ConfirmListener arg0) {
        return delegate.removeConfirmListener(arg0);
    }

    @Override
    public boolean removeReturnListener(ReturnListener arg0) {
        return delegate.removeReturnListener(arg0);
    }

    @Override
    public void removeShutdownListener(ShutdownListener arg0) {
        delegate.removeShutdownListener(arg0);
    }

    @Override
    public Command rpc(Method arg0) throws IOException {
        return delegate.rpc(arg0);
    }

    @Override
    public void setDefaultConsumer(Consumer arg0) {
        delegate.setDefaultConsumer(arg0);
    }

    @Override
    public AMQP.Tx.CommitOk txCommit() throws IOException {
        return delegate.txCommit();
    }

    @Override
    public AMQP.Tx.RollbackOk txRollback() throws IOException {
        return delegate.txRollback();
    }

    @Override
    public AMQP.Tx.SelectOk txSelect() throws IOException {
        return delegate.txSelect();
    }

    @Override
    public boolean waitForConfirms() throws InterruptedException {
        return delegate.waitForConfirms();
    }

    @Override
    public boolean waitForConfirms(long arg0) throws InterruptedException, TimeoutException {
        return delegate.waitForConfirms(arg0);
    }

    @Override
    public void waitForConfirmsOrDie() throws IOException, InterruptedException {
        delegate.waitForConfirmsOrDie();
    }

    @Override
    public void waitForConfirmsOrDie(long arg0) throws IOException, InterruptedException, TimeoutException {
        delegate.waitForConfirmsOrDie(arg0);
    }
}
