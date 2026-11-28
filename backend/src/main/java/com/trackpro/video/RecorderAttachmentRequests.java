package com.trackpro.video;

import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Async;
import org.springframework.transaction.event.*;

@Component
public class RecorderAttachmentRequests {
    private final RecorderCommandService commands;
    private final VideoEvidenceRequests evidence;
    public RecorderAttachmentRequests(RecorderCommandService commands,VideoEvidenceRequests evidence){this.commands=commands;this.evidence=evidence;}
    @Async("telemetryExecutor") @TransactionalEventListener(phase=TransactionPhase.AFTER_COMMIT,fallbackExecution=true)
    public void receive(RecorderAttachmentRequested request){
        try{if(request.requestId()!=null)evidence.dispatch(request.requestId());else commands.requestAttachments(request.device(),request.identifier());}
        catch(RuntimeException unavailable){org.slf4j.LoggerFactory.getLogger(RecorderAttachmentRequests.class).warn("Recorder attachment request deferred ({})",unavailable.getClass().getSimpleName());}
    }
}
