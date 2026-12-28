package io.koraframework.camunda.engine.bpmn.transaction;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import org.camunda.bpm.engine.impl.cfg.TransactionState;
import org.camunda.bpm.engine.impl.interceptor.CommandContext;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;

class KoraTransactionContextTests {

    @ParameterizedTest
    @EnumSource(TransactionState.class)
    void failedListenerIsLoggedWithStateAndException(TransactionState state) {
        var connection = Mockito.mock(CamundaTransactionManager.TransactionConnection.class);
        var transactionManager = Mockito.mock(CamundaTransactionManager.class);
        Mockito.when(transactionManager.currentConnection()).thenReturn(connection);
        var failure = new IllegalStateException();
        var context = new KoraTransactionContext(Mockito.mock(CommandContext.class), transactionManager);
        context.addTransactionListener(state, commandContext -> {
            throw failure;
        });

        var log = (Logger) LoggerFactory.getLogger(KoraTransactionContext.class);
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        log.addAppender(events);
        try {
            switch (state) {
                case COMMITTING, COMMITTED -> context.commit();
                case ROLLINGBACK, ROLLED_BACK -> context.rollback();
            }
        } finally {
            log.detachAppender(events);
        }

        assertThat(events.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).isEqualTo("Camunda transaction listener failed in transaction state " + state);
            assertThat(event.getThrowableProxy()).isInstanceOfSatisfying(ThrowableProxy.class, proxy -> assertThat(proxy.getThrowable()).isSameAs(failure));
        });
    }
}
