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
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;

/**
 * A channel that only supports registering a consumer, generated from the {@link Channel} interface of
 * amqp-client: a plain class, as the native test cannot use mocks or dynamic proxies.
 */
class StubChannel implements Channel {

    Consumer consumer;

    @Override
    public String basicConsume(String arg0, boolean arg1, Consumer arg2) {
        consumer = arg2;
        return "consumer-tag";
    }

    @Override
    public void abort() throws IOException {
        throw new UnsupportedOperationException("abort");
    }

    @Override
    public void abort(int arg0, String arg1) throws IOException {
        throw new UnsupportedOperationException("abort");
    }

    @Override
    public void addConfirmListener(ConfirmListener arg0) {
        throw new UnsupportedOperationException("addConfirmListener");
    }

    @Override
    public ConfirmListener addConfirmListener(ConfirmCallback arg0, ConfirmCallback arg1) {
        throw new UnsupportedOperationException("addConfirmListener");
    }

    @Override
    public ReturnListener addReturnListener(ReturnCallback arg0) {
        throw new UnsupportedOperationException("addReturnListener");
    }

    @Override
    public void addReturnListener(ReturnListener arg0) {
        throw new UnsupportedOperationException("addReturnListener");
    }

    @Override
    public void addShutdownListener(ShutdownListener arg0) {
        throw new UnsupportedOperationException("addShutdownListener");
    }

    @Override
    public CompletableFuture<Command> asyncCompletableRpc(Method arg0) throws IOException {
        throw new UnsupportedOperationException("asyncCompletableRpc");
    }

    @Override
    public void asyncRpc(Method arg0) throws IOException {
        throw new UnsupportedOperationException("asyncRpc");
    }

    @Override
    public void basicAck(long arg0, boolean arg1) throws IOException {
        throw new UnsupportedOperationException("basicAck");
    }

    @Override
    public void basicCancel(String arg0) throws IOException {
        throw new UnsupportedOperationException("basicCancel");
    }

    @Override
    public String basicConsume(String arg0, Consumer arg1) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, DeliverCallback arg1, CancelCallback arg2) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, DeliverCallback arg1, ConsumerShutdownSignalCallback arg2) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, String arg2, Consumer arg3) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, DeliverCallback arg2, CancelCallback arg3) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, DeliverCallback arg2, ConsumerShutdownSignalCallback arg3) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, Map<String, Object> arg2, Consumer arg3) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, DeliverCallback arg1, CancelCallback arg2, ConsumerShutdownSignalCallback arg3) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, String arg2, DeliverCallback arg3, CancelCallback arg4) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, String arg2, DeliverCallback arg3, ConsumerShutdownSignalCallback arg4) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, DeliverCallback arg2, CancelCallback arg3, ConsumerShutdownSignalCallback arg4) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, Map<String, Object> arg2, DeliverCallback arg3, CancelCallback arg4) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, Map<String, Object> arg2, DeliverCallback arg3, ConsumerShutdownSignalCallback arg4) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, String arg2, DeliverCallback arg3, CancelCallback arg4, ConsumerShutdownSignalCallback arg5) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, Map<String, Object> arg2, DeliverCallback arg3, CancelCallback arg4, ConsumerShutdownSignalCallback arg5) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, String arg2, boolean arg3, boolean arg4, Map<String, Object> arg5, Consumer arg6) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, String arg2, boolean arg3, boolean arg4, Map<String, Object> arg5, DeliverCallback arg6, CancelCallback arg7) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, String arg2, boolean arg3, boolean arg4, Map<String, Object> arg5, DeliverCallback arg6, ConsumerShutdownSignalCallback arg7) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public String basicConsume(String arg0, boolean arg1, String arg2, boolean arg3, boolean arg4, Map<String, Object> arg5, DeliverCallback arg6, CancelCallback arg7, ConsumerShutdownSignalCallback arg8) throws IOException {
        throw new UnsupportedOperationException("basicConsume");
    }

    @Override
    public GetResponse basicGet(String arg0, boolean arg1) throws IOException {
        throw new UnsupportedOperationException("basicGet");
    }

    @Override
    public void basicNack(long arg0, boolean arg1, boolean arg2) throws IOException {
        throw new UnsupportedOperationException("basicNack");
    }

    @Override
    public void basicPublish(String arg0, String arg1, AMQP.BasicProperties arg2, byte[] arg3) throws IOException {
        throw new UnsupportedOperationException("basicPublish");
    }

    @Override
    public void basicPublish(String arg0, String arg1, boolean arg2, AMQP.BasicProperties arg3, byte[] arg4) throws IOException {
        throw new UnsupportedOperationException("basicPublish");
    }

    @Override
    public void basicPublish(String arg0, String arg1, boolean arg2, boolean arg3, AMQP.BasicProperties arg4, byte[] arg5) throws IOException {
        throw new UnsupportedOperationException("basicPublish");
    }

    @Override
    public void basicPublish(String arg0, String arg1, boolean arg2, boolean arg3, AMQP.BasicProperties arg4, ByteBuffer arg5, WriteListener arg6) throws IOException {
        throw new UnsupportedOperationException("basicPublish");
    }

    @Override
    public void basicQos(int arg0) throws IOException {
        throw new UnsupportedOperationException("basicQos");
    }

    @Override
    public void basicQos(int arg0, boolean arg1) throws IOException {
        throw new UnsupportedOperationException("basicQos");
    }

    @Override
    public void basicQos(int arg0, int arg1, boolean arg2) throws IOException {
        throw new UnsupportedOperationException("basicQos");
    }

    @Override
    public AMQP.Basic.RecoverOk basicRecover() throws IOException {
        throw new UnsupportedOperationException("basicRecover");
    }

    @Override
    public AMQP.Basic.RecoverOk basicRecover(boolean arg0) throws IOException {
        throw new UnsupportedOperationException("basicRecover");
    }

    @Override
    public void basicReject(long arg0, boolean arg1) throws IOException {
        throw new UnsupportedOperationException("basicReject");
    }

    @Override
    public void clearConfirmListeners() {
        throw new UnsupportedOperationException("clearConfirmListeners");
    }

    @Override
    public void clearReturnListeners() {
        throw new UnsupportedOperationException("clearReturnListeners");
    }

    @Override
    public void close() throws IOException, TimeoutException {
        throw new UnsupportedOperationException("close");
    }

    @Override
    public void close(int arg0, String arg1) throws IOException, TimeoutException {
        throw new UnsupportedOperationException("close");
    }

    @Override
    public AMQP.Confirm.SelectOk confirmSelect() throws IOException {
        throw new UnsupportedOperationException("confirmSelect");
    }

    @Override
    public long consumerCount(String arg0) throws IOException {
        throw new UnsupportedOperationException("consumerCount");
    }

    @Override
    public AMQP.Exchange.BindOk exchangeBind(String arg0, String arg1, String arg2) throws IOException {
        throw new UnsupportedOperationException("exchangeBind");
    }

    @Override
    public AMQP.Exchange.BindOk exchangeBind(String arg0, String arg1, String arg2, Map<String, Object> arg3) throws IOException {
        throw new UnsupportedOperationException("exchangeBind");
    }

    @Override
    public void exchangeBindNoWait(String arg0, String arg1, String arg2, Map<String, Object> arg3) throws IOException {
        throw new UnsupportedOperationException("exchangeBindNoWait");
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclare(String arg0, BuiltinExchangeType arg1) throws IOException {
        throw new UnsupportedOperationException("exchangeDeclare");
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclare(String arg0, String arg1) throws IOException {
        throw new UnsupportedOperationException("exchangeDeclare");
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclare(String arg0, BuiltinExchangeType arg1, boolean arg2) throws IOException {
        throw new UnsupportedOperationException("exchangeDeclare");
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclare(String arg0, String arg1, boolean arg2) throws IOException {
        throw new UnsupportedOperationException("exchangeDeclare");
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclare(String arg0, BuiltinExchangeType arg1, boolean arg2, boolean arg3, Map<String, Object> arg4) throws IOException {
        throw new UnsupportedOperationException("exchangeDeclare");
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclare(String arg0, String arg1, boolean arg2, boolean arg3, Map<String, Object> arg4) throws IOException {
        throw new UnsupportedOperationException("exchangeDeclare");
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclare(String arg0, BuiltinExchangeType arg1, boolean arg2, boolean arg3, boolean arg4, Map<String, Object> arg5) throws IOException {
        throw new UnsupportedOperationException("exchangeDeclare");
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclare(String arg0, String arg1, boolean arg2, boolean arg3, boolean arg4, Map<String, Object> arg5) throws IOException {
        throw new UnsupportedOperationException("exchangeDeclare");
    }

    @Override
    public void exchangeDeclareNoWait(String arg0, BuiltinExchangeType arg1, boolean arg2, boolean arg3, boolean arg4, Map<String, Object> arg5) throws IOException {
        throw new UnsupportedOperationException("exchangeDeclareNoWait");
    }

    @Override
    public void exchangeDeclareNoWait(String arg0, String arg1, boolean arg2, boolean arg3, boolean arg4, Map<String, Object> arg5) throws IOException {
        throw new UnsupportedOperationException("exchangeDeclareNoWait");
    }

    @Override
    public AMQP.Exchange.DeclareOk exchangeDeclarePassive(String arg0) throws IOException {
        throw new UnsupportedOperationException("exchangeDeclarePassive");
    }

    @Override
    public AMQP.Exchange.DeleteOk exchangeDelete(String arg0) throws IOException {
        throw new UnsupportedOperationException("exchangeDelete");
    }

    @Override
    public AMQP.Exchange.DeleteOk exchangeDelete(String arg0, boolean arg1) throws IOException {
        throw new UnsupportedOperationException("exchangeDelete");
    }

    @Override
    public void exchangeDeleteNoWait(String arg0, boolean arg1) throws IOException {
        throw new UnsupportedOperationException("exchangeDeleteNoWait");
    }

    @Override
    public AMQP.Exchange.UnbindOk exchangeUnbind(String arg0, String arg1, String arg2) throws IOException {
        throw new UnsupportedOperationException("exchangeUnbind");
    }

    @Override
    public AMQP.Exchange.UnbindOk exchangeUnbind(String arg0, String arg1, String arg2, Map<String, Object> arg3) throws IOException {
        throw new UnsupportedOperationException("exchangeUnbind");
    }

    @Override
    public void exchangeUnbindNoWait(String arg0, String arg1, String arg2, Map<String, Object> arg3) throws IOException {
        throw new UnsupportedOperationException("exchangeUnbindNoWait");
    }

    @Override
    public int getChannelNumber() {
        throw new UnsupportedOperationException("getChannelNumber");
    }

    @Override
    public ShutdownSignalException getCloseReason() {
        throw new UnsupportedOperationException("getCloseReason");
    }

    @Override
    public Connection getConnection() {
        throw new UnsupportedOperationException("getConnection");
    }

    @Override
    public Consumer getDefaultConsumer() {
        throw new UnsupportedOperationException("getDefaultConsumer");
    }

    @Override
    public long getNextPublishSeqNo() {
        throw new UnsupportedOperationException("getNextPublishSeqNo");
    }

    @Override
    public boolean isOpen() {
        throw new UnsupportedOperationException("isOpen");
    }

    @Override
    public long messageCount(String arg0) throws IOException {
        throw new UnsupportedOperationException("messageCount");
    }

    @Override
    public void notifyListeners() {
        throw new UnsupportedOperationException("notifyListeners");
    }

    @Override
    public AMQP.Queue.BindOk queueBind(String arg0, String arg1, String arg2) throws IOException {
        throw new UnsupportedOperationException("queueBind");
    }

    @Override
    public AMQP.Queue.BindOk queueBind(String arg0, String arg1, String arg2, Map<String, Object> arg3) throws IOException {
        throw new UnsupportedOperationException("queueBind");
    }

    @Override
    public void queueBindNoWait(String arg0, String arg1, String arg2, Map<String, Object> arg3) throws IOException {
        throw new UnsupportedOperationException("queueBindNoWait");
    }

    @Override
    public AMQP.Queue.DeclareOk queueDeclare() throws IOException {
        throw new UnsupportedOperationException("queueDeclare");
    }

    @Override
    public AMQP.Queue.DeclareOk queueDeclare(String arg0, boolean arg1, boolean arg2, boolean arg3, Map<String, Object> arg4) throws IOException {
        throw new UnsupportedOperationException("queueDeclare");
    }

    @Override
    public void queueDeclareNoWait(String arg0, boolean arg1, boolean arg2, boolean arg3, Map<String, Object> arg4) throws IOException {
        throw new UnsupportedOperationException("queueDeclareNoWait");
    }

    @Override
    public AMQP.Queue.DeclareOk queueDeclarePassive(String arg0) throws IOException {
        throw new UnsupportedOperationException("queueDeclarePassive");
    }

    @Override
    public AMQP.Queue.DeleteOk queueDelete(String arg0) throws IOException {
        throw new UnsupportedOperationException("queueDelete");
    }

    @Override
    public AMQP.Queue.DeleteOk queueDelete(String arg0, boolean arg1, boolean arg2) throws IOException {
        throw new UnsupportedOperationException("queueDelete");
    }

    @Override
    public void queueDeleteNoWait(String arg0, boolean arg1, boolean arg2) throws IOException {
        throw new UnsupportedOperationException("queueDeleteNoWait");
    }

    @Override
    public AMQP.Queue.PurgeOk queuePurge(String arg0) throws IOException {
        throw new UnsupportedOperationException("queuePurge");
    }

    @Override
    public AMQP.Queue.UnbindOk queueUnbind(String arg0, String arg1, String arg2) throws IOException {
        throw new UnsupportedOperationException("queueUnbind");
    }

    @Override
    public AMQP.Queue.UnbindOk queueUnbind(String arg0, String arg1, String arg2, Map<String, Object> arg3) throws IOException {
        throw new UnsupportedOperationException("queueUnbind");
    }

    @Override
    public boolean removeConfirmListener(ConfirmListener arg0) {
        throw new UnsupportedOperationException("removeConfirmListener");
    }

    @Override
    public boolean removeReturnListener(ReturnListener arg0) {
        throw new UnsupportedOperationException("removeReturnListener");
    }

    @Override
    public void removeShutdownListener(ShutdownListener arg0) {
        throw new UnsupportedOperationException("removeShutdownListener");
    }

    @Override
    public Command rpc(Method arg0) throws IOException {
        throw new UnsupportedOperationException("rpc");
    }

    @Override
    public void setDefaultConsumer(Consumer arg0) {
        throw new UnsupportedOperationException("setDefaultConsumer");
    }

    @Override
    public AMQP.Tx.CommitOk txCommit() throws IOException {
        throw new UnsupportedOperationException("txCommit");
    }

    @Override
    public AMQP.Tx.RollbackOk txRollback() throws IOException {
        throw new UnsupportedOperationException("txRollback");
    }

    @Override
    public AMQP.Tx.SelectOk txSelect() throws IOException {
        throw new UnsupportedOperationException("txSelect");
    }

    @Override
    public boolean waitForConfirms() throws InterruptedException {
        throw new UnsupportedOperationException("waitForConfirms");
    }

    @Override
    public boolean waitForConfirms(long arg0) throws InterruptedException, TimeoutException {
        throw new UnsupportedOperationException("waitForConfirms");
    }

    @Override
    public void waitForConfirmsOrDie() throws IOException, InterruptedException {
        throw new UnsupportedOperationException("waitForConfirmsOrDie");
    }

    @Override
    public void waitForConfirmsOrDie(long arg0) throws IOException, InterruptedException, TimeoutException {
        throw new UnsupportedOperationException("waitForConfirmsOrDie");
    }
}
