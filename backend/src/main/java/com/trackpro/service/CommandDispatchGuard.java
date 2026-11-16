package com.trackpro.service;

import com.trackpro.exception.BadRequestException;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.security.PlatformCapability;
import java.util.*;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Final check between a committed submission claim and provider/camera dispatch. The device row stays locked while the
 * command is handed to its transport, so a transfer, SIM change or licence release cannot interleave with the send.
 */
@Service
public class CommandDispatchGuard {
    private static final Logger log=LoggerFactory.getLogger(CommandDispatchGuard.class);
    private final NamedParameterJdbcTemplate jdbc;private final DeviceDirectoryService directory;private final DeviceLicenceGate licences;private final DeviceCommandLedger ledger;private final TransactionTemplate tx;
    public CommandDispatchGuard(NamedParameterJdbcTemplate jdbc,DeviceDirectoryService directory,DeviceLicenceGate licences,DeviceCommandLedger ledger,PlatformTransactionManager manager){
        this.jdbc=jdbc;this.directory=directory;this.licences=licences;this.ledger=ledger;
        tx=new TransactionTemplate(manager);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);tx.setTimeout(60);
    }
    /** What the caller was authorised against. A null licence module skips the licence check; a null SIM means the transport does not use one. */
    public record Authorised(UUID deviceId,UUID organisationId,String simNumber,String licenceModule,PlatformCapability capability){}
    public static final class Rejected extends BadRequestException{public Rejected(){super("The device's account, licence or SIM changed after this command was authorised. It was not sent.");}}

    private record Outcome<T>(T value,RuntimeException error){}
    /**
     * Runs {@code send} while holding the device row lock. A transport failure is rethrown only after the lock
     * transaction ends, so evidence the transport wrote (for example a failed camera command log) is kept.
     */
    public <T> T dispatch(UUID key,Authorised authorised,Supplier<T> send){
        Outcome<T> outcome=tx.execute(status->{
            if(!stillAuthorised(authorised)){
                status.setRollbackOnly();
                ledger.finish(key,"REJECTED",null);
                throw new Rejected();
            }
            try{return new Outcome<>(send.get(),null);}
            catch(RuntimeException failed){return new Outcome<>(null,failed);}
        });
        if(outcome==null)throw new IllegalStateException("Missing dispatch outcome");
        if(outcome.error()!=null)throw outcome.error();
        return outcome.value();
    }
    private boolean stillAuthorised(Authorised authorised){
        try{
            var rows=jdbc.queryForList("SELECT organisation_id,sim_number FROM devices WHERE id=:id FOR UPDATE",Map.of("id",authorised.deviceId()));
            if(rows.isEmpty())return false;
            var row=rows.get(0);
            if(!Objects.equals(authorised.organisationId(),row.get("organisation_id")))return false;
            if(authorised.simNumber()!=null&&!authorised.simNumber().equals(row.get("sim_number")))return false;
            directory.require(authorised.deviceId(),authorised.capability());
            if(authorised.licenceModule()!=null&&!licences.permits(authorised.deviceId(),authorised.licenceModule()))return false;
            return true;
        }catch(RuntimeException changed){
            log.warn("Command dispatch re-verification failed for device {} ({})",authorised.deviceId(),changed.getClass().getSimpleName());
            return false;
        }
    }
}
