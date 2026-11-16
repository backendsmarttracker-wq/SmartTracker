package com.trackpro.security;

import com.trackpro.exception.NotFoundException;
import com.trackpro.model.UserEntity;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.UserRepository;
import com.trackpro.repository.DeviceRepository;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Central resolved scope. Missing organisation never expands access to other personal accounts. */
@Component
public class TenantAccess {
    public record Context(UUID userId,UUID organisationId,boolean root){}
    private static final UUID NO_ORGANISATION=new UUID(0,0);
    private final UserRepository users;private final DeviceRepository devices;
    public TenantAccess(UserRepository users,DeviceRepository devices){this.users=users;this.devices=devices;}
    public Context resolve(){
        var principal=CurrentUser.principal();
        UserEntity user=users.findById(principal.userId()).orElseThrow(()->new NotFoundException("Account not found"));
        return new Context(principal.userId(),user.getOrganisation()==null?null:user.getOrganisation().getId(),CurrentUser.isRoot());
    }
    public DeviceEntity device(UUID id){
        var scope=resolve();
        return (scope.root()?devices.findById(id):devices.findByIdAndOwnerOrOrganisation(id,scope.userId(),scope.organisationId()==null?NO_ORGANISATION:scope.organisationId()))
                .orElseThrow(()->new NotFoundException("Device not found"));
    }
    public UserEntity driver(UUID id){
        var scope=resolve();
        return (scope.root()?users.findById(id):users.findAccessibleScorecardSubject(id,scope.userId(),scope.organisationId()==null?NO_ORGANISATION:scope.organisationId()))
                .orElseThrow(()->new NotFoundException("Driver not found"));
    }
    public void organisation(UUID id){
        var scope=resolve();
        if(!scope.root()&&(scope.organisationId()==null||!scope.organisationId().equals(id)))throw new NotFoundException("Organisation not found");
    }
}
