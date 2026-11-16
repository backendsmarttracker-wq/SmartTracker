package com.trackpro.service;

import com.trackpro.exception.BadRequestException;
import java.util.UUID;

/** Safety-sensitive submissions are keyed by the client; the server never invents a key that would defeat retry de-duplication. */
public final class IdempotencyKeys {
    private IdempotencyKeys(){}
    public static final String MESSAGE="A valid Idempotency-Key header (UUID) is required for this command. Reuse the same key when retrying.";
    public static UUID require(String header){
        if(header==null||header.isBlank())throw new BadRequestException(MESSAGE);
        try{
            String value=header.trim();
            UUID key=UUID.fromString(value);
            if(!key.toString().equalsIgnoreCase(value))throw new IllegalArgumentException("Non-canonical key");
            return key;
        }catch(IllegalArgumentException invalid){throw new BadRequestException(MESSAGE);}
    }
}
