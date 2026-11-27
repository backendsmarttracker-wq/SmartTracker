package com.trackpro.service;

import java.time.Duration;
import java.time.Instant;

/** A timeout or missing telemetry is never positive evidence for a fill or drain. */
public final class FuelEventEvidence {
    private FuelEventEvidence(){}
    public record Verdict(String status,String reason,int count,Instant stableSince,boolean gap){}
    public static Verdict next(double baseline,double previous,double current,double threshold,Instant onset,Instant last,
                               Instant stableSince,Instant at,int count,boolean gap,boolean stationary){
        if(!at.isAfter(last))return new Verdict("PENDING","Awaiting a newer sample",count,stableSince,gap);
        boolean broken=gap||Duration.between(last,at).compareTo(Duration.ofMinutes(5))>0;
        double noise=Math.max(1,threshold*.2);
        if(Math.abs(current-baseline)<=noise)return new Verdict("FALSE","Reading recovered to the pre-event baseline",count+1,at,broken);
        if(Math.signum(current-baseline)!=Math.signum(previous-baseline))return new Verdict("FALSE","Reading reversed across the pre-event baseline",count+1,at,broken);
        boolean stable=Math.abs(current-previous)<=noise;
        Instant since=stable?stableSince:at;int evidence=stable?count+1:1;
        if(!broken&&stationary&&evidence>=3&&Duration.between(since,at).compareTo(Duration.ofMinutes(3))>=0&&Math.abs(current-baseline)>=threshold)
            return new Verdict("CONFIRMED","Sustained level change with continuous follow-up readings and stationary onset",evidence,since,false);
        return new Verdict("PENDING",broken?"Reporting gap: manual review required":!stationary?"Stationary onset was not established: manual review required":"Awaiting three minutes of stable follow-up evidence",evidence,since,broken);
    }
}
