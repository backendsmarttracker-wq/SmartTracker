package com.trackpro.service;
import com.trackpro.dto.admin.*;
import com.trackpro.exception.*;
import com.trackpro.model.RoleName;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.*;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service @Transactional(readOnly=true)
public class AccountUserService {
    private final UserRepository users;private final AdminUserService administration;private final AccountScopeResolver scopes;private final AccountTree tree;
    public AccountUserService(UserRepository users,AdminUserService administration,AccountScopeResolver scopes,AccountTree tree){this.users=users;this.administration=administration;this.scopes=scopes;this.tree=tree;}
    public Page<AdminUserDto> list(UUID account,Pageable page,String search){
        require(account,PlatformCapability.USER_READ);bounds(page);if(search.length()>200)throw new BadRequestException("Search is too long");
        String escaped=search.strip().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_");
        var stable=PageRequest.of(page.getPageNumber(),page.getPageSize(),page.getSort().and(Sort.by("id")));
        return users.accountDirectory(account,escaped.isEmpty()?"":"%"+escaped+"%",stable).map(AdminUserService::toDto);
    }
    @Transactional public AdminUserDto create(UUID account,AdminCreateUserRequest request){
        require(account,PlatformCapability.USER_MANAGE);if(!tree.active(account))throw new BadRequestException("Account is not active");
        if(request.organisationId()!=null&&!account.equals(request.organisationId()))throw new BadRequestException("User must belong to the selected account");
        if(!Set.of("TENANT_ADMIN","FLEET_MANAGER","VIEWER","DRIVER").contains(request.role()))throw new BadRequestException("Choose a tenant role; platform and root authority cannot be delegated here");
        return administration.create(new AdminCreateUserRequest(request.email(),request.displayName(),request.password(),request.role(),account));
    }
    @Transactional public AdminUserDto enabled(UUID account,UUID id,boolean enabled){target(account,id);return administration.setEnabled(id,enabled);}
    @Transactional public void delete(UUID account,UUID id){target(account,id);administration.delete(id);}
    private void target(UUID account,UUID id){
        require(account,PlatformCapability.USER_MANAGE);var user=users.findById(id).orElseThrow(()->new NotFoundException("User not found"));
        if(user.getOrganisation()==null||!account.equals(user.getOrganisation().getId())||user.getRoles().stream().anyMatch(role->Set.of(RoleName.SUPER_ADMIN,RoleName.PLATFORM_SUPER_ADMIN,RoleName.PLATFORM_ADMIN).contains(role.getName())))throw new NotFoundException("Tenant user not found");
        if(id.equals(CurrentUser.userId()))throw new BadRequestException("Use your profile or ask another administrator to change your access");
    }
    private void require(UUID id,PlatformCapability capability){if(!scopes.resolve(capability).permits(id))throw new org.springframework.security.access.AccessDeniedException("Account is outside your managed accounts");}
    private void bounds(Pageable page){if(page.isUnpaged()||page.getPageSize()>200||page.getOffset()>1000000)throw new BadRequestException("Choose a page size of at most 200");for(var order:page.getSort())if(!Set.of("id","displayName","email","enabled","createdAt").contains(order.getProperty()))throw new BadRequestException("Unsupported user sort");}
}
