package com.trackpro.service;

import com.trackpro.dto.organisation.*;
import com.trackpro.exception.*;
import com.trackpro.model.OrganisationEntity;
import com.trackpro.repository.OrganisationRepository;
import com.trackpro.security.*;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Accounts are a capability-scoped tree. Topology cannot be changed through profile edits. */
@Service @Transactional(readOnly=true)
public class AccountDirectoryService {
    @org.springframework.beans.factory.annotation.Autowired
    private com.trackpro.licensing.LicenceGateway trialLicences;
    private static final Set<String> STATUSES=Set.of("Active","Trial","Suspended","Churned");
    private final OrganisationRepository accounts;
    private final AccountScopeResolver scopes;
    private final AccountTree tree;
    private final AuditTrail audit;
    private final AccountRetentionGuard retention;
    private final AccountSessionRevoker sessions;
    public AccountDirectoryService(OrganisationRepository accounts,AccountScopeResolver scopes,AccountTree tree,AuditTrail audit,AccountRetentionGuard retention,AccountSessionRevoker sessions){this.accounts=accounts;this.scopes=scopes;this.tree=tree;this.audit=audit;this.retention=retention;this.sessions=sessions;}

    public Page<OrganisationDto> list(Pageable page,String search,String plan,String status){
        if(page.isUnpaged()||page.getPageSize()>200||page.getOffset()>1000000)throw new BadRequestException("Choose a page size of at most 200");
        for(var order:page.getSort())if(!Set.of("id","name","slug","plan","status","vehicleLimit","createdAt").contains(order.getProperty()))throw new BadRequestException("Unsupported account sort");
        if(search==null||search.length()>200)throw new BadRequestException("Search must be at most 200 characters");
        var scope=scopes.resolve(PlatformCapability.ACCOUNT_READ);
        var ids=scope.accountIds().isEmpty()?Set.of(new UUID(0,0)):scope.accountIds();
        String escaped=search.strip().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_");
        Pageable stable=PageRequest.of(page.getPageNumber(),page.getPageSize(),page.getSort().and(Sort.by("id")));
        return accounts.directory(scope.global(),ids,escaped.isEmpty()?"":"%"+escaped+"%",plan==null?"":plan,status==null?"":status,stable).map(AdminOrganisationService::toDto);
    }
    public OrganisationDto get(UUID id){return AdminOrganisationService.toDto(require(id,PlatformCapability.ACCOUNT_READ,false));}
    public record Access(boolean canManage,boolean canCreateTopLevel,UUID ownAccountId,Set<UUID> manageableAccountIds,boolean canManageUsersGlobally,Set<UUID> manageableUserAccountIds,boolean canReadUsersGlobally,Set<UUID> readableUserAccountIds){}
    public Access access(){var scope=scopes.resolve(PlatformCapability.ACCOUNT_MANAGE);var userScope=scopes.resolve(PlatformCapability.USER_MANAGE);var readUsers=scopes.resolve(PlatformCapability.USER_READ);return new Access(scope.global()||!scope.accountIds().isEmpty(),scope.global(),scope.ownAccountId(),scope.accountIds(),userScope.global(),userScope.accountIds(),readUsers.global(),readUsers.accountIds());}

    @org.springframework.beans.factory.annotation.Autowired(required=false) private AlertRuleService alertRules;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private com.trackpro.licensing.LicenceLifecycle licencePolicies;
    @Transactional
    public OrganisationDto create(OrganisationCreateRequest request){
        if(request.trialDays()!=null&&!CurrentUser.isProtectedRoot())throw new AccessDeniedException("Only the protected root owner can issue live trial access");
        var scope=scopes.resolve(PlatformCapability.ACCOUNT_MANAGE);
        if(request.parentId()==null&&!scope.global())throw new AccessDeniedException("Choose a managed parent account");
        if(request.parentId()!=null&&!scope.permits(request.parentId()))throw new AccessDeniedException("Parent account is outside your managed accounts");
        UUID root=tree.validateChild(request.parentId());
        if(root!=null){accounts.lockById(root).orElseThrow(()->new NotFoundException("Parent account not found"));tree.validateChild(request.parentId());}
        if(accounts.existsBySlug(request.slug()))throw new BadRequestException("Account slug is already in use");
        var row=new OrganisationEntity();row.setId(UUID.randomUUID());row.setName(request.name().strip());row.setSlug(request.slug());row.setAdminEmail(request.adminEmail().strip());row.setParentId(request.parentId());
        if(request.adminEmail()!=null&&!request.adminEmail().isBlank())row.setAdminEmail(request.adminEmail());
        if(request.plan()!=null&&!request.plan().isBlank())row.setPlan(com.trackpro.licensing.LicencePlan.parse(request.plan()).label());
        row.setVehicleLimit(request.vehicleLimit());validateLimit(row,request.vehicleLimit());
        if(request.trialDays()!=null){
            if(request.trialDays()<1||request.trialDays()>365)throw new BadRequestException("Trial duration must be 1–365 days");
            row.setStatus("Trial");row.setVehicleLimit(5);row.setUserLimit(3);
            validateLimit(row,5);
            row.setTrialExpiresAt(java.time.Instant.now().plus(java.time.Duration.ofDays(request.trialDays())));
        }
        accounts.saveAndFlush(row);audit.account(scope.userId(),row.getId(),row.getParentId(),"CREATE",row.getStatus());
        if(alertRules!=null)alertRules.seedDefaults(row);
        if(licencePolicies!=null)licencePolicies.seedDefault(row.getId());
        if(request.trialDays()!=null)trialLicences.issue(new com.trackpro.licensing.LicenceGateway.InventoryRequest(row.getPlan(),row.getId(),5,request.trialDays()));
        return AdminOrganisationService.toDto(row);
    }
    @Transactional
    public OrganisationDto update(UUID id,OrganisationUpdateRequest request){
        var scope=scopes.resolve(PlatformCapability.ACCOUNT_MANAGE);
        if(!scope.permits(id))throw new AccessDeniedException("Account is outside your managed accounts");
        UUID root=tree.root(id);accounts.lockById(root).orElseThrow(()->new NotFoundException("Account not found"));
        var row=require(id,PlatformCapability.ACCOUNT_MANAGE,true);
        String previousStatus=row.getStatus();
        if((row.isPlatformDefault()||DefaultTenant.ID.equals(id))&&((request.name()!=null&&!row.getName().equals(request.name()))||(request.status()!=null&&!"Active".equals(request.status()))))throw new BadRequestException("Default fleet account identity and active status are protected");
        if(request.name()!=null){if(request.name().isBlank())throw new BadRequestException("Account name is required");row.setName(request.name().strip());}
        if(request.plan()!=null&&!request.plan().isBlank())row.setPlan(com.trackpro.licensing.LicencePlan.parse(request.plan()).label());
        // No administrator (root included) may change their own account's status: a self-suspension or churn
        // would lock out the caller and every descendant; a parent account administrator must make that change.
        if(request.status()!=null&&!request.status().equals(previousStatus)&&id.equals(scope.ownAccountId()))throw new AccessDeniedException("You cannot change the status of your own account; ask a parent account administrator");
        if(request.status()!=null){if(!STATUSES.contains(request.status()))throw new BadRequestException("Choose a valid account status");row.setStatus(request.status());}
        if(request.vehicleLimit()>0){
            if(row.getTrialExpiresAt()!=null&&request.vehicleLimit()>5)throw new BadRequestException("Live trials allow at most 5 vehicles");
            if(!scope.global()&&id.equals(scope.ownAccountId())&&request.vehicleLimit()>row.getVehicleLimit())throw new AccessDeniedException("Your parent account controls this limit");
            validateLimit(row,request.vehicleLimit());row.setVehicleLimit(request.vehicleLimit());
        }
        accounts.saveAndFlush(row);if(!Objects.equals(previousStatus,row.getStatus()))sessions.revoke(id);audit.account(scope.userId(),id,row.getParentId(),"UPDATE",row.getStatus());
        return AdminOrganisationService.toDto(row);
    }
    @Transactional
    public void delete(UUID id){
        var scope=scopes.resolve(PlatformCapability.ACCOUNT_MANAGE);
        if(!scope.permits(id))throw new NotFoundException("Account not found");
        accounts.lockById(tree.root(id)).orElseThrow(()->new NotFoundException("Account not found"));
        var row=require(id,PlatformCapability.ACCOUNT_MANAGE,true);
        if(row.isPlatformDefault()||DefaultTenant.ID.equals(id))throw new BadRequestException("Default fleet account cannot be deleted");
        retention.requireEmpty(id);accounts.delete(row);accounts.flush();audit.account(scope.userId(),id,row.getParentId(),"DELETE",row.getStatus());
    }
    private OrganisationEntity require(UUID id,PlatformCapability capability,boolean lock){
        if(!scopes.resolve(capability).permits(id))throw new NotFoundException("Account not found");
        return (lock?accounts.lockById(id):accounts.findById(id)).orElseThrow(()->new NotFoundException("Account not found"));
    }
    private void validateLimit(OrganisationEntity row,int limit){
        if(limit<1||limit>1000000)throw new BadRequestException("Vehicle limit must be between 1 and 1000000");
        if(row.getParentId()!=null){var parent=accounts.findById(row.getParentId()).orElseThrow(()->new NotFoundException("Parent account not found"));if(limit>parent.getVehicleLimit())throw new BadRequestException("Vehicle limit exceeds the parent account limit");}
        for(var child:accounts.findChildIds(List.of(row.getId()),PageRequest.of(0,1001))){var existing=accounts.findById(child).orElseThrow();if(existing.getVehicleLimit()>limit)throw new BadRequestException("Reduce child account limits before reducing this account limit");}
    }
}
