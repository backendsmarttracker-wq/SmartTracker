package com.trackpro.service;
import org.springframework.transaction.support.*;

/** Ephemeral effects follow commit; durable provider delivery uses its own persisted worker. */
public final class CommittedEffects {
    private CommittedEffects(){}
    public static void run(Runnable action){
        Runnable guarded=()->{try{action.run();}catch(RuntimeException unavailable){org.slf4j.LoggerFactory.getLogger(CommittedEffects.class).warn("Committed live effect unavailable ({})",unavailable.getClass().getSimpleName());}};
        if(TransactionSynchronizationManager.isActualTransactionActive()&&TransactionSynchronizationManager.isSynchronizationActive())
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void afterCommit(){guarded.run();}});
        else guarded.run();
    }
}
