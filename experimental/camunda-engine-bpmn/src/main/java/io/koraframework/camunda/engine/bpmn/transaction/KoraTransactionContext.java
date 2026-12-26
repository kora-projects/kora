package io.koraframework.camunda.engine.bpmn.transaction;

import org.camunda.bpm.engine.impl.cfg.TransactionContext;
import org.camunda.bpm.engine.impl.cfg.TransactionListener;
import org.camunda.bpm.engine.impl.cfg.TransactionState;
import org.camunda.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class KoraTransactionContext implements TransactionContext {

    private static final Logger logger = LoggerFactory.getLogger(KoraTransactionContext.class);

    private final CommandContext commandContext;
    private final CamundaTransactionManager transactionManager;

    private final List<TransactionListener> beforeCommit = new CopyOnWriteArrayList<>();
    private final List<TransactionListener> afterCommit = new CopyOnWriteArrayList<>();
    private final List<TransactionListener> beforeRollback = new CopyOnWriteArrayList<>();
    private final List<TransactionListener> afterRollback = new CopyOnWriteArrayList<>();
    private volatile TransactionState lastTransactionState = null;

    public KoraTransactionContext(CommandContext commandContext,
                                  CamundaTransactionManager transactionManager) {
        this.transactionManager = transactionManager;
        this.commandContext = commandContext;
    }

    @Override
    public void commit() {
        this.lastTransactionState = TransactionState.COMMITTING;
        executeListeners(beforeCommit);

        var connection = transactionManager.currentConnection();
        connection.commit();

        this.lastTransactionState = TransactionState.COMMITTED;
        executeListeners(afterCommit);
    }

    @Override
    public void rollback() {
        this.lastTransactionState = TransactionState.ROLLINGBACK;
        executeListeners(beforeRollback);

        var connection = transactionManager.currentConnection();
        connection.rollback();

        this.lastTransactionState = TransactionState.ROLLED_BACK;
        executeListeners(afterRollback);
    }

    @Override
    public void addTransactionListener(TransactionState transactionState, TransactionListener transactionListener) {
        switch (transactionState) {
            case COMMITTING -> beforeCommit.add(transactionListener);
            case COMMITTED -> afterCommit.add(transactionListener);
            case ROLLINGBACK -> beforeRollback.add(transactionListener);
            case ROLLED_BACK -> afterRollback.add(transactionListener);
        }
    }

    @Override
    public boolean isTransactionActive() {
        return this.lastTransactionState != null
            && this.lastTransactionState != TransactionState.ROLLINGBACK
            && this.lastTransactionState != TransactionState.ROLLED_BACK;
    }

    private void executeListeners(List<TransactionListener> listeners) {
        for (TransactionListener listener : listeners) {
            try {
                listener.execute(commandContext);
            } catch (Exception e) {
                logger.warn("Camunda transaction listener failed in transaction state {}", lastTransactionState, e);
            }
        }
    }
}
