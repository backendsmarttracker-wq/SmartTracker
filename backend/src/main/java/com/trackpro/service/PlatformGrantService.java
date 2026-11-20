package com.trackpro.service;

import com.trackpro.exception.*;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.*;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PlatformGrantService {
    public record Grant(PlatformCapability capability,UUID organisationId,boolean platformWide){}
    private final UserRepository users;private final OrganisationRepository accounts;private final PlatformAdminGrantRepository grants;private final RefreshTokenRepository refresh;private final AuditTrail audit;
    public PlatformGrantService(UserRepository users,OrganisationRepository accounts,PlatformAdminGrantRepository grants,RefreshTokenRepository refresh,AuditTrail audit){this.users=users;this.accounts=accounts;this.grants=grants;this.refresh=refresh;this.audit=audit;}
    @Transactional(readOnly=true)
    public List<Grant> list(UUID userId){root();target(users.findById(userId).orElseThrow(()->new NotFoundException("Platform administrator not found")));return grants.findByUserId(userId).stream().map(row->new Grant(row.getCapability(),row.getOrganisationId(),row.isPlatformWide())).toList();}
    @Transactional
    public List<Grant> replace(UUID userId,List<Grant> requested){
        root();if(requested==null||requested.size()>100)throw new BadRequestException("Supply at most 100 explicit grants");
        var user=users.findForAuthenticationUpdate(userId).orElseThrow(()->new NotFoundException("Platform administrator not found"));target(user);
        var unique=new HashSet<Grant>();
        for(var grant:requested){
            if(grant==null||grant.capability()==null||grant.platformWide()==(grant.organisationId()!=null))throw new BadRequestException("Each capability needs an explicit account or platform-wide scope");
            if(!unique.add(grant))throw new BadRequestException("Duplicate capability scope");
            if(grant.organisationId()!=null&&!accounts.existsById(grant.organisationId()))throw new NotFoundException("Grant account not found");
        }
        var previous=grants.findByUserId(userId);var next=new ArrayList<PlatformAdminGrant>();
        for(var grant:requested){var row=new PlatformAdminGrant();row.setId(UUID.randomUUID());row.setUserId(userId);row.setCapability(grant.capability());row.setOrganisationId(grant.organisationId());row.setPlatformWide(grant.platformWide());row.setGrantedBy(CurrentUser.userId());row.setCreatedAt(Instant.now());next.add(row);}
        grants.deleteByUserId(userId);grants.flush();grants.saveAll(next);
        user.setTokenVersion(Math.addExact(user.getTokenVersion(),1));users.save(user);refresh.revokeAllForUser(userId,Instant.now());
        audit.grantsChanged(CurrentUser.userId(),userId,previous,next);
        return List.copyOf(requested);
    }
    private static void root(){if(!CurrentUser.isRoot())throw new org.springframework.security.access.AccessDeniedException("Only the root owner can delegate platform authority");}
    private static void target(UserEntity user){
        var roles=user.getRoles().stream().map(RoleEntity::getName).toList();
        if(roles.contains(RoleName.SUPER_ADMIN)||roles.contains(RoleName.PLATFORM_SUPER_ADMIN)||!roles.contains(RoleName.PLATFORM_ADMIN))throw new BadRequestException("Choose a delegated platform administrator; root authority cannot be modified here");
    }
}
