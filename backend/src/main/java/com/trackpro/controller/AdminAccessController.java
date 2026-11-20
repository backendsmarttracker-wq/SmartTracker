package com.trackpro.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.exception.*;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.CurrentUser;
import com.trackpro.service.FleetRecordsChanged;
import jakarta.transaction.Transactional;
import java.time.Instant;
import java.util.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/access")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class AdminAccessController {
    private final UserRepository users;private final RoleRepository roles;private final FleetRecordRepository records;private final RefreshTokenRepository refresh;private final ObjectMapper mapper;private final PasswordEncoder passwords;private final ApplicationEventPublisher events;
    public AdminAccessController(UserRepository users,RoleRepository roles,FleetRecordRepository records,RefreshTokenRepository refresh,ObjectMapper mapper,PasswordEncoder passwords,ApplicationEventPublisher events){this.users=users;this.roles=roles;this.records=records;this.refresh=refresh;this.mapper=mapper;this.passwords=passwords;this.events=events;}
    public record Assignment(UUID profileId) {}
    @PutMapping("/users/{id}/profile") @Transactional
    public Map<String,Object> assign(@PathVariable UUID id,@RequestBody Assignment request){
        var user=users.findById(id).orElseThrow(()->new NotFoundException("User not found"));
        if(user.getRoles().stream().anyMatch(role->role.getName()==RoleName.SUPER_ADMIN))throw new BadRequestException("Root administrators retain their built-in role");
        if(com.trackpro.security.PlatformRoles.isPlatformSuper(user)&&!CurrentUser.isProtectedRoot())throw new org.springframework.security.access.AccessDeniedException("Only the protected root owner can change a platform super administrator's role");
        String roleName=null;
        if(request.profileId()!=null){
            var profile=records.findById(request.profileId()).filter(record->record.isActive()&&record.getRecordType().equals("OPS_ROLE_PROFILE")).orElseThrow(()->new NotFoundException("Active role profile not found"));
            try{roleName=mapper.readTree(profile.getPayload()).path("baseRole").asText();}catch(Exception invalid){throw new BadRequestException("Role profile could not be read");}
            RoleName base;try{base=RoleName.valueOf(roleName);}catch(Exception invalid){throw new BadRequestException("Invalid base role");}
            if(base==RoleName.SUPER_ADMIN||base==RoleName.PLATFORM_SUPER_ADMIN||base==RoleName.PLATFORM_ADMIN)throw new BadRequestException("Tenant profiles cannot grant platform authority");
            var role=roles.findByName(base).orElseThrow(()->new NotFoundException("Base role not found"));user.getRoles().clear();user.getRoles().add(role);
        }
        user.setAccessProfileId(request.profileId());revoke(user);users.save(user);audit("ROLE_PROFILE_ASSIGNED",user,request.profileId()==null?"Built-in base role retained":request.profileId().toString());
        events.publishEvent(new FleetRecordsChanged());var result=new LinkedHashMap<String,Object>();result.put("userId",id);result.put("profileId",request.profileId());result.put("baseRole",roleName);result.put("sessionsRevoked",true);return result;
    }
    public record ResetRequest(UUID userId,String action,String confirmation,String password) {}
    @PostMapping("/reset") @Transactional
    public Map<String,Object> reset(@RequestBody ResetRequest request){
        var actor=users.findById(CurrentUser.userId()).orElseThrow(()->new NotFoundException("Administrator not found"));
        if(request.password()==null||request.password().length()>1024||!passwords.matches(request.password(),actor.getPasswordHash()))throw new BadRequestException("Administrator password is incorrect");
        if(request.userId()==null)throw new BadRequestException("Choose a user");var user=users.findById(request.userId()).orElseThrow(()->new NotFoundException("User not found"));
        if(com.trackpro.security.PlatformRoles.isProtected(user)&&!CurrentUser.isProtectedRoot())throw new org.springframework.security.access.AccessDeniedException("Only the protected root owner can manage a protected account");
        if(request.confirmation()==null||!request.confirmation().trim().equalsIgnoreCase(user.getEmail()))throw new BadRequestException("Enter the selected user's email to confirm");
        int changed;
        if("REVOKE_SESSIONS".equals(request.action())){revoke(user);users.save(user);changed=1;}
        else if("RESET_PREFERENCES".equals(request.action())){var preferences=records.findByCreatedByIdAndRecordTypeOrderByUpdatedAtDesc(user.getId(),"PREFERENCES");changed=preferences.size();records.deleteAll(preferences);}
        else throw new BadRequestException("Choose a supported reset action");
        audit(request.action(),user,"Records changed: "+changed);events.publishEvent(new FleetRecordsChanged());return Map.of("userId",user.getId(),"action",request.action(),"changed",changed);
    }
    private void revoke(UserEntity user){user.setTokenVersion(Math.addExact(user.getTokenVersion(),1));refresh.revokeAllForUser(user.getId(),Instant.now());}
    private void audit(String action,UserEntity target,String detail){var actor=users.findById(CurrentUser.userId()).orElseThrow(()->new NotFoundException("Administrator not found"));var row=new FleetRecord();row.setRecordType("AUDIT");row.setCreatedBy(actor);row.setOrganisation(target.getOrganisation());row.setName(action+" "+target.getId());row.setPayload(mapper.createObjectNode().put("action",action).put("userId",target.getId().toString()).put("detail",detail).toString());records.save(row);}
}
