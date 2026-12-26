package io.koraframework.camunda.engine.bpmn.transaction;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import org.camunda.bpm.engine.impl.cfg.TransactionState;
import org.camunda.bpm.engine.impl.interceptor.CommandContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

class KoraTransactionContextTests {

    private final Logger logger = (Logger) LoggerFactory.getLogger(KoraTransactionContext.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final KoraTransactionContext context = new KoraTransactionContext(
        mock(CommandContext.class), mock(CamundaTransactionManager.class, RETURNS_DEEP_STUBS));

    @BeforeEach
    void attachAppender() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        logger.detachAppender(appender);
    }

    @Test
    void commitLogsListenerFailuresWithThrowable() {
        var beforeCommit = new IllegalStateException();
        var afterCommit = new IllegalStateException("after commit");
        context.addTransactionListener(TransactionState.COMMITTING, _ -> {
            throw beforeCommit;
        });
        context.addTransactionListener(TransactionState.COMMITTED, _ -> {
            throw afterCommit;
        });

        context.commit();

        assertThat(loggedThrowables()).containsExactly(beforeCommit, afterCommit);
    }

    @Test
    void rollbackLogsListenerFailuresWithThrowable() {
        var beforeRollback = new IllegalStateException();
        var afterRollback = new IllegalStateException("after rollback");
        context.addTransactionListener(TransactionState.ROLLINGBACK, _ -> {
            throw beforeRollback;
        });
        context.addTransactionListener(TransactionState.ROLLED_BACK, _ -> {
            throw afterRollback;
        });

        context.rollback();

        assertThat(loggedThrowables()).containsExactly(beforeRollback, afterRollback);
    }

    private List<Throwable> loggedThrowables() {
        return appender.list.stream()
            .map(event -> event.getThrowableProxy() instanceof ThrowableProxy proxy ? proxy.getThrowable() : null)
            .toList();
    }
}
