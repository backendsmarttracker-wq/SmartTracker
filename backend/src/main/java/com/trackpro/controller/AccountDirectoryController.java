package com.trackpro.controller;

import com.trackpro.dto.organisation.*;
import com.trackpro.service.AccountDirectoryService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.data.domain.*;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/accounts")
public class AccountDirectoryController {
    private final AccountDirectoryService service;private final com.trackpro.service.AccountUserService users;private final com.trackpro.service.DeviceDirectoryService devices;
    public AccountDirectoryController(AccountDirectoryService service,com.trackpro.service.AccountUserService users,com.trackpro.service.DeviceDirectoryService devices){this.service=service;this.users=users;this.devices=devices;}
    @GetMapping("/access") public AccountDirectoryService.Access access(){return service.access();}
    @GetMapping public Page<OrganisationDto> list(@PageableDefault(size=20,sort="name") Pageable page,@RequestParam(defaultValue="")String search,@RequestParam(required=false)String plan,@RequestParam(required=false)String status){return service.list(page,search,plan,status);}
    @GetMapping("/{id}") public OrganisationDto get(@PathVariable UUID id){return service.get(id);}
    @PostMapping @ResponseStatus(HttpStatus.CREATED) public OrganisationDto create(@Valid @RequestBody OrganisationCreateRequest request){return service.create(request);}
    @PutMapping("/{id}") public OrganisationDto update(@PathVariable UUID id,@Valid @RequestBody OrganisationUpdateRequest request){return service.update(id,request);}
    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void delete(@PathVariable UUID id){service.delete(id);}
    @GetMapping("/{id}/devices") public Page<com.trackpro.dto.device.DeviceDto> devices(@PathVariable UUID id,@PageableDefault(size=20) Pageable page,@RequestParam(defaultValue="")String search){service.get(id);return devices.page(page,search,java.util.List.of(id));}
    @GetMapping("/{id}/users") public Page<com.trackpro.dto.admin.AdminUserDto> users(@PathVariable UUID id,@PageableDefault(size=20) Pageable page,@RequestParam(defaultValue="")String search){return users.list(id,page,search);}
    @PostMapping("/{id}/users") @ResponseStatus(HttpStatus.CREATED) public com.trackpro.dto.admin.AdminUserDto createUser(@PathVariable UUID id,@Valid @RequestBody com.trackpro.dto.admin.AdminCreateUserRequest request){return users.create(id,request);}
    public record Enabled(@jakarta.validation.constraints.NotNull Boolean enabled){}
    @PatchMapping("/{id}/users/{userId}") public com.trackpro.dto.admin.AdminUserDto enabled(@PathVariable UUID id,@PathVariable UUID userId,@Valid @RequestBody Enabled request){return users.enabled(id,userId,request.enabled());}
    @DeleteMapping("/{id}/users/{userId}") @ResponseStatus(HttpStatus.NO_CONTENT) public void deleteUser(@PathVariable UUID id,@PathVariable UUID userId){users.delete(id,userId);}
}
