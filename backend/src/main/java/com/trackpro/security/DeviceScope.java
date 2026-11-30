package com.trackpro.security;

import com.trackpro.repository.OrganisationRepository;
import java.util.*;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/** Shared SQL boundary for fleet aggregates; a selected tenant never expands actor permissions. */
@Component
public class DeviceScope {
    private static final UUID NONE=new UUID(0,0);
    private final AccountScopeResolver resolver;private final OrganisationRepository accounts;private final AccountTree tree;
    public DeviceScope(AccountScopeResolver resolver,OrganisationRepository accounts,AccountTree tree){this.resolver=resolver;this.accounts=accounts;this.tree=tree;}
    public record Selection(UUID actor,boolean global,boolean personal,Set<UUID> accounts){
        public MapSqlParameterSource parameters(){return new MapSqlParameterSource("actor",actor).addValue("globalScope",global)
                .addValue("personalScope",personal).addValue("accountIds",accounts.isEmpty()?Set.of(NONE):accounts);}
    }
    public Selection resolve(List<UUID> requested){
        return resolve(requested,PlatformCapability.DEVICE_READ);
    }
    public Selection resolve(List<UUID> requested,PlatformCapability capability){
        var scope=resolver.resolve(capability);
        if(requested==null)return new Selection(scope.userId(),scope.global(),scope.personalAssignments(),scope.accountIds());
        if(requested.size()>1000)throw new com.trackpro.exception.BadRequestException("Select at most 1000 accounts");
        var selected=new LinkedHashSet<UUID>(requested);
        for(UUID id:selected){
            if(id==null||!scope.permits(id)||!accounts.existsById(id))throw new AccessDeniedException("Selected account is unavailable");
            if(capability.write()&&(!accounts.findById(id).map(account->AccountStatus.operational(account.getStatus())).orElse(false)||!tree.active(id)))throw new AccessDeniedException("Selected account or an ancestor is not active");
        }
        return new Selection(scope.userId(),false,false,Collections.unmodifiableSet(selected));
    }
    /**
     * Fleet scope used for counts and fleet registers: the live map only shows vehicles whose account is operational
     * (Active/Trial), so the dashboard, vehicle and device registers apply the same rule and every page agrees.
     */
    public static String fleetPredicate(){
        return predicate()+" AND EXISTS(SELECT 1 FROM organisations fo WHERE fo.id=d.organisation_id AND lower(fo.status) IN "+AccountStatus.OPERATIONAL_SQL+")";
    }
    public static String predicate(){
        // Archived devices (V58) never belong to a live fleet scope. Secondary account links (V102) grant read visibility;
        // writes re-check the owning account (DeviceDirectoryService.require).
        return """
          (d.archived_at IS NULL AND (:globalScope=true OR d.organisation_id IN (:accountIds)
            OR EXISTS(SELECT 1 FROM device_account_links dl WHERE dl.device_id=d.id AND dl.organisation_id IN (:accountIds))
            OR (:personalScope=true AND
            (d.owner_user_id=:actor OR EXISTS(SELECT 1 FROM device_user_assignments du WHERE du.device_id=d.id AND du.user_id=:actor)))))
          """;
    }
}
