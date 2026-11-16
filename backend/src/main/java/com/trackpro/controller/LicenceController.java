package com.trackpro.controller;

import com.trackpro.licensing.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/licences")
public class LicenceController {
    private final LicenceGateway gateway;
    private final LicenceOperations operations;
    private final LicenceReconciliation reconciliation;
    @org.springframework.beans.factory.annotation.Autowired private LicenceLifecycle lifecycle;
    @GetMapping("/policy") public LicenceLifecycle.Policy policy(@RequestParam UUID organisationId){return lifecycle.get(organisationId);}
    @PostMapping("/policy") public LicenceLifecycle.Policy policy(@Valid @RequestBody Policy request){return lifecycle.save(request.organisationId(),request.graceDays(),request.autoRenew(),request.leadDays());}
    public record Policy(@NotNull UUID organisationId,@Min(0)@Max(30)int graceDays,boolean autoRenew,@Min(0)@Max(60)int leadDays){}
    public LicenceController(LicenceGateway gateway,LicenceOperations operations,LicenceReconciliation reconciliation){this.gateway=gateway;this.operations=operations;this.reconciliation=reconciliation;}
    @GetMapping("/reconciliation") @org.springframework.security.access.prepost.PreAuthorize("hasRole('SUPER_ADMIN')")
    public Page<LicenceReconciliation.Check> reconciliation(@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size,@RequestParam(defaultValue="")String search){return reconciliation.list(page,size,search);}
    @GetMapping("/access") public LicenceGateway.Access access(){return gateway.access();}
    @GetMapping("/catalogue") public List<LicencePlan.CatalogueEntry> catalogue(){return Arrays.stream(LicencePlan.values()).map(LicencePlan::entry).toList();}
    @GetMapping public Page<LicenceGateway.Pack> inventory(@RequestParam(required=false)UUID organisationId,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size,@RequestParam(defaultValue="")String search,@RequestParam(defaultValue="")String sort){return gateway.inventory(organisationId,page,size,search,sort);}
    @GetMapping("/consumption") public Page<LicenceGateway.Consumption> consumption(@RequestParam(required=false)UUID organisationId,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size,@RequestParam(defaultValue="")String search,@RequestParam(defaultValue="")String sort){return gateway.consumption(organisationId,page,size,search,sort);}
    @GetMapping("/devices") public Page<LicenceGateway.EligibleDevice> devices(@RequestParam UUID organisationId,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size,@RequestParam(defaultValue="")String search){return gateway.devices(organisationId,page,size,search);}
    @PostMapping @ResponseStatus(HttpStatus.CREATED) public com.fasterxml.jackson.databind.JsonNode issue(@RequestHeader("Idempotency-Key")UUID key,@Valid @RequestBody Issue request){return operations.execute(key,"issue",request,()->Map.of("id",gateway.issue(new LicenceGateway.InventoryRequest(request.plan(),request.organisationId(),request.quantity(),request.durationDays()))));}
    @PostMapping("/{id}/delegate") @ResponseStatus(HttpStatus.CREATED) public com.fasterxml.jackson.databind.JsonNode delegate(@PathVariable UUID id,@RequestHeader("Idempotency-Key")UUID key,@Valid @RequestBody Delegate request){return operations.execute(key,"delegate:"+id,request,()->Map.of("id",gateway.delegate(id,request.organisationId(),request.quantity())));}
    @PostMapping("/{id}/assign") public com.fasterxml.jackson.databind.JsonNode assign(@PathVariable UUID id,@RequestHeader("Idempotency-Key")UUID key,@Valid @RequestBody Device request){return operations.execute(key,"assign:"+id,request,()->gateway.assign(id,request.deviceId(),false));}
    @PostMapping("/{id}/renew") public com.fasterxml.jackson.databind.JsonNode renew(@PathVariable UUID id,@RequestHeader("Idempotency-Key")UUID key,@Valid @RequestBody Device request){return operations.execute(key,"renew:"+id,request,()->gateway.assign(id,request.deviceId(),true));}
    @PostMapping("/{id}/revoke") @ResponseStatus(HttpStatus.NO_CONTENT) public void revoke(@PathVariable UUID id,@RequestHeader("Idempotency-Key")UUID key){operations.execute(key,"revoke:"+id,Map.of(),()->{gateway.revoke(id);return Map.of("ok",true);});}
    @PostMapping("/devices/{id}/release") @ResponseStatus(HttpStatus.NO_CONTENT) public void release(@PathVariable UUID id,@RequestHeader("Idempotency-Key")UUID key){operations.execute(key,"release:"+id,Map.of(),()->{gateway.release(id);return Map.of("ok",true);});}
    public record Issue(@NotBlank @Size(max=32)String plan,UUID organisationId,@Min(1)@Max(1000)int quantity,@Min(1)@Max(3660)int durationDays){}
    public record Delegate(@NotNull UUID organisationId,@Min(1)@Max(1000)int quantity){}
    public record Device(@NotNull UUID deviceId){}
}
