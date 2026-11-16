package com.trackpro.security;

import com.trackpro.exception.*;
import com.trackpro.model.RoleName;
import com.trackpro.repository.*;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Account topology and platform capabilities are explicit, separate from functional module permissions. */
@Component
public class AccountScopeResolver {
    public record Scope(UUID userId,UUID ownAccountId,boolean global,boolean personalAssignments,Set<UUID> accountIds){
        public Scope{accountIds=Collections.unmodifiableSet(new LinkedHashSet<>(accountIds));}
        public boolean permits(UUID account){return global||account!=null&&accountIds.contains(account);}
    }
    private final UserRepository users;private final PlatformAdminGrantRepository grants;private final AccountTree tree;
    public AccountScopeResolver(UserRepository users,PlatformAdminGrantRepository grants,AccountTree tree){this.users=users;this.grants=grants;this.tree=tree;}
    @Transactional(readOnly=true)
    public Scope resolve(PlatformCapability capability){
        return forVerifiedActor(CurrentUser.userId(),capability);
    }
    /** Background delivery uses a server-verified session identity, never a caller-supplied token role. */
    @Transactional(readOnly=true)
    public Scope forVerifiedActor(UUID actor,PlatformCapability capability){
        if(actor==null)throw new UnauthorizedException("Account unavailable");
        var user=users.findById(actor).orElseThrow(()->new UnauthorizedException("Account unavailable"));
        if(!user.isEnabled())throw new UnauthorizedException("Account unavailable");
        var roles=user.getRoles().stream().map(role->role.getName()).toList();
        UUID own=user.getOrganisation()==null?null:user.getOrganisation().getId();
        if(roles.isEmpty())return new Scope(actor,own,false,false,Set.of());
        if(roles.contains(RoleName.SUPER_ADMIN))return new Scope(actor,own,true,false,Set.of());
        if(roles.contains(RoleName.PLATFORM_ADMIN)){
            var ids=new TreeSet<UUID>();
            for(var grant:grants.findByUserIdAndCapability(actor,capability)){
                if(grant.isPlatformWide())return new Scope(actor,own,true,false,Set.of());
                if(grant.getOrganisationId()!=null)ids.addAll(tree.subtree(grant.getOrganisationId()));
                if(ids.size()>10000)throw new IllegalStateException("Delegated account scope exceeds safety limit");
            }
            return new Scope(actor,own,false,false,ids);
        }
        boolean admin=roles.contains(RoleName.TENANT_ADMIN)||roles.contains(RoleName.ADMIN);
        boolean manager=roles.contains(RoleName.FLEET_MANAGER);
        if(capability==PlatformCapability.USER_READ&&!admin)return new Scope(actor,own,false,false,Set.of());
        boolean writer=admin||manager&&(capability==PlatformCapability.DEVICE_MANAGE||capability==PlatformCapability.SUPPORT_OPERATE);
        if(capability.write()&&!writer)return new Scope(actor,own,false,false,Set.of());
        if(own==null)return new Scope(actor,null,false,!capability.write(),Set.of());
        if(!Set.of("active","trial").contains(String.valueOf(user.getOrganisation().getStatus()).toLowerCase(Locale.ROOT))||!tree.active(own))return new Scope(actor,own,false,false,Set.of());
        return new Scope(actor,own,false,false,admin?tree.subtree(own):Set.of(own));
    }
}
