package io.koraframework.jms;

import io.koraframework.jms.telemetry.JmsConsumerTelemetryConfig;
import io.koraframework.jms.telemetry.impl.NoopJmsConsumerTelemetry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import javax.jms.Connection;
import javax.jms.ConnectionFactory;
import javax.jms.JMSException;
import javax.jms.Message;
import javax.jms.MessageConsumer;
import javax.jms.Session;
import java.time.Duration;
import java.util.concurrent.BlockingDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class JmsMessageListenerContainerInterruptTest {

    private final BlockingDeque<Message> queue = new LinkedBlockingDeque<>();
    private final BlockingDeque<Message> uncommitted = new LinkedBlockingDeque<>();
    private final BlockingDeque<Message> handled = new LinkedBlockingDeque<>();
    private final CompletableFuture<Thread> listenerThread = new CompletableFuture<>();
    private final Message message = Mockito.mock(Message.class);
    private final MessageConsumer consumer = Mockito.mock(MessageConsumer.class);
    private final Session session = Mockito.mock(Session.class);
    private final ConnectionFactory connectionFactory = Mockito.mock(ConnectionFactory.class);
    private final JmsMessageListener listener = Mockito.mock(JmsMessageListener.class);
    private final JmsMessageListenerContainer container = new JmsMessageListenerContainer(
        connectionFactory, new Config("queue", 1, null), listener, (_, _) -> NoopJmsConsumerTelemetry.INSTANCE
    );

    @BeforeEach
    void setUp() throws JMSException {
        Mockito.when(consumer.receiveNoWait()).thenAnswer(_ -> {
            listenerThread.complete(Thread.currentThread());
            var received = queue.poll();
            if (received != null) {
                uncommitted.add(received);
            }
            return received;
        });
        Mockito.when(session.createConsumer(Mockito.any(), Mockito.any())).thenReturn(consumer);
        Mockito.doAnswer(_ -> {
            uncommitted.clear();
            return null;
        }).when(session).commit();
        Mockito.doAnswer(_ -> uncommitted.drainTo(queue)).when(session).rollback();
        Mockito.doAnswer(_ -> uncommitted.drainTo(queue)).when(session).close();
        var connection = Mockito.mock(Connection.class);
        Mockito.when(connection.createSession(true, Session.SESSION_TRANSACTED)).thenReturn(session);
        Mockito.when(connectionFactory.createConnection()).thenReturn(connection);
    }

    @AfterEach
    void tearDown() {
        container.release();
    }

    @Test
    void messageIsRedeliveredWhenListenerThrowsInterruptedException() throws Exception {
        queue.add(message);
        Mockito.doAnswer(_ -> {
            throw new InterruptedException();
        }).doAnswer(invocation -> handled.add(invocation.getArgument(1))).when(listener).onMessage(Mockito.any(), Mockito.any());

        container.init();

        assertThat(handled.poll(5, TimeUnit.SECONDS)).isSameAs(message);
    }

    @Test
    void interruptWhileQueueIsEmptyDoesNotRollback() throws Exception {
        container.init();
        var thread = listenerThread.get(5, TimeUnit.SECONDS);
        Mockito.verify(session, Mockito.timeout(5000)).commit();

        thread.interrupt();

        Mockito.verify(session, Mockito.timeout(5000).times(2)).commit();
        Mockito.verify(consumer, Mockito.atMost(4)).receiveNoWait();
        Mockito.verify(session, Mockito.never()).rollback();
    }

    @Test
    void releaseReturnsMessageOfRunningListenerToQueue() throws Exception {
        queue.add(message);
        var started = new CountDownLatch(1);
        Mockito.doAnswer(_ -> {
            started.countDown();
            Thread.sleep(Duration.ofMinutes(1));
            return null;
        }).when(listener).onMessage(Mockito.any(), Mockito.any());
        container.init();
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        container.release();

        assertThat(listenerThread.get().join(Duration.ofSeconds(5))).isTrue();
        assertThat(queue).containsExactly(message);
        Mockito.verify(listener).onMessage(Mockito.any(), Mockito.any());
        Mockito.verify(session, Mockito.never()).commit();
    }

    private record Config(String queueName, int threads, JmsConsumerTelemetryConfig telemetry) implements JmsListenerContainerConfig {}
}
