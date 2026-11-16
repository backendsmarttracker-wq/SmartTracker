package com.trackpro.sms;

import com.trackpro.sms.dto.OutboundSmsResult;
import org.springframework.stereotype.Component;

/** Explicit disabled mode; it never contacts a provider or claims delivery. */
@Component
public final class DisabledSmsProvider implements SmsProvider {
    @Override public String getProviderName(){return "none";}
    @Override public OutboundSmsResult send(String to,String message){return OutboundSmsResult.failed(to,"none");}
    @Override public OutboundSmsResult checkStatus(String messageId){return OutboundSmsResult.failed(null,"none");}
}
