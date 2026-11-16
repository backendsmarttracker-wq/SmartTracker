package com.trackpro.service;

import com.trackpro.controller.MaintenanceController.MaintenanceDto;
import com.trackpro.exception.*;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.*;
import com.trackpro.service.FleetService.MaintenanceRequest;
import java.time.Instant;
import java.util.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.*;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Historical records retain their account ownership; new linked work requires device entitlement. */
@Service @Transactional(readOnly=true)
public class MaintenanceWorkspaceService {
    private static final UUID NONE=new UUID(0,0);
    private static final Set<String> STATUSES=Set.of("PENDING","IN_PROGRESS","DONE","COMPLETED","OVERDUE","CANCELLED");
    private final NamedParameterJdbcTemplate jdbc;
    private final AccountScopeResolver scopes;
    private final AccountTree tree;
    private final OrganisationRepository accounts;
    private final UserRepository users;
    private final MaintenanceRepository records;
    private final DeviceDirectoryService devices;
    private final DeviceLicenceGate licences;
    private final ApplicationEventPublisher events;
    private final AuditTrail audit;
    public MaintenanceWorkspaceService(NamedParameterJdbcTemplate jdbc,AccountScopeResolver scopes,AccountTree tree,OrganisationRepository accounts,
            UserRepository users,MaintenanceRepository records,DeviceDirectoryService devices,DeviceLicenceGate licences,ApplicationEventPublisher events,AuditTrail audit){
        this.jdbc=jdbc;this.scopes=scopes;this.tree=tree;this.accounts=accounts;this.users=users;this.records=records;this.devices=devices;this.licences=licences;this.events=events;this.audit=audit;
    }
    private static String predicate(){return "(:globalScope=true OR m.organisation_id IN (:ids) OR (:personal=true AND m.organisation_id IS NULL AND m.created_by=:actor))";}
    private MapSqlParameterSource parameters(AccountScopeResolver.Scope scope,List<UUID> selected){
        Set<UUID> ids=scope.accountIds();boolean global=scope.global(),personal=scope.personalAssignments();
        if(selected!=null){
            if(selected.size()>1000)throw new BadRequestException("Select at most 1000 accounts");
            for(UUID id:selected)if(id==null||!scope.permits(id)||!accounts.existsById(id))throw new AccessDeniedException("Selected account is unavailable");
            ids=new LinkedHashSet<>(selected);global=false;personal=false;
        }
        return new MapSqlParameterSource("globalScope",global).addValue("ids",ids.isEmpty()?Set.of(NONE):ids).addValue("personal",personal).addValue("actor",scope.userId());
    }
    public Page<MaintenanceDto> list(Pageable pageable,String query,List<UUID> selected,String status){
        if(pageable.isUnpaged()||pageable.getPageSize()>200||pageable.getOffset()>1_000_000)throw new BadRequestException("Choose a page size of at most 200");
        if(query==null||query.length()>200)throw new BadRequestException("Search must be at most 200 characters");
        if(status!=null&&!status.isBlank()&&!STATUSES.contains(status))throw new BadRequestException("Choose a valid work order status");
        var params=parameters(scopes.resolve(PlatformCapability.DEVICE_READ),selected)
                .addValue("search","%"+query.trim().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%")
                .addValue("status",status==null?"":status).addValue("limit",pageable.getPageSize()).addValue("offset",pageable.getOffset());
        String where=" FROM maintenance_records m WHERE "+predicate()+" AND (lower(m.task) LIKE :search ESCAPE '!' OR lower(coalesce(m.vehicle_plate,'')) LIKE :search ESCAPE '!') AND (:status='' OR m.status=:status)";
        long total=jdbc.queryForObject("SELECT count(*)"+where,params,Long.class);
        var rows=jdbc.query("SELECT m.*"+where+" ORDER BY "+order(pageable.getSort())+",m.id LIMIT :limit OFFSET :offset",params,MaintenanceWorkspaceService::row);
        return new PageImpl<>(rows,pageable,total);
    }
    private static MaintenanceDto row(java.sql.ResultSet r,int index)throws java.sql.SQLException {
        return new MaintenanceDto(r.getObject("id",UUID.class),r.getObject("device_id",UUID.class),r.getObject("organisation_id",UUID.class),r.getString("vehicle_plate"),r.getString("task"),r.getString("status"),
                r.getDate("due_date")==null?null:r.getDate("due_date").toLocalDate(),r.getTimestamp("completed_at")==null?null:r.getTimestamp("completed_at").toInstant(),r.getBigDecimal("cost"),r.getString("notes"),r.getTimestamp("created_at").toInstant());
    }
    public List<MaintenanceDto> report(Instant from,Instant to,List<UUID> selected,boolean attention){
        FuelReportService.validatePeriod(from,to);
        var parameters=parameters(scopes.resolve(PlatformCapability.DEVICE_READ),selected).addValue("from",java.sql.Timestamp.from(from)).addValue("to",java.sql.Timestamp.from(to))
                .addValue("dayEnd",java.sql.Date.valueOf(to.minusNanos(1).atZone(java.time.ZoneId.of("Africa/Lagos")).toLocalDate()));
        String filter=attention?" AND m.due_date<=:dayEnd AND upper(m.status) NOT IN ('DONE','COMPLETED','CANCELLED')":" AND m.created_at>=:from AND m.created_at<:to";
        var rows=jdbc.query("SELECT m.* FROM maintenance_records m WHERE "+predicate()+filter+" ORDER BY "+(attention?"m.due_date ASC":"m.created_at DESC")+",m.id LIMIT 10001",parameters,MaintenanceWorkspaceService::row);
        if(rows.size()>10000)throw new BadRequestException("This synchronous report supports at most 10000 records. Choose a shorter period or narrower account scope.");
        return rows;
    }
    public Set<UUID> unlinkedIds(Collection<UUID> ids,List<UUID> selected){
        if(ids.isEmpty())return Set.of();if(ids.size()>1000)throw new BadRequestException("Select at most 1000 work orders");
        var parameters=parameters(scopes.resolve(PlatformCapability.DEVICE_READ),selected).addValue("records",ids);
        return Set.copyOf(jdbc.queryForList("SELECT m.id FROM maintenance_records m WHERE m.id IN (:records) AND m.device_id IS NULL AND "+predicate(),parameters,UUID.class));
    }
    private String order(Sort sort){
        if(sort.isUnsorted())return "m.due_date ASC NULLS LAST";
        if(sort.stream().count()>2)throw new BadRequestException("Choose at most two sort columns");
        var result=new ArrayList<String>();for(var entry:sort){String column=switch(entry.getProperty()){
            case "task"->"m.task";case "vehiclePlate"->"m.vehicle_plate";case "status"->"m.status";case "dueDate"->"m.due_date";case "cost"->"m.cost";case "createdAt"->"m.created_at";default->throw new BadRequestException("Unknown work order sort column");};result.add(column+" "+entry.getDirection().name()+" NULLS LAST");}return String.join(",",result);
    }
    @Transactional public MaintenanceRecord create(MaintenanceRequest request){
        validate(request);var scope=scopes.resolve(PlatformCapability.DEVICE_MANAGE);
        var device=request.deviceId()==null?null:devices.require(request.deviceId(),PlatformCapability.DEVICE_READ);
        UUID account=request.organisationId()!=null?request.organisationId():device!=null&&device.getOrganisation()!=null?device.getOrganisation().getId():scope.ownAccountId()!=null?scope.ownAccountId():DefaultTenant.ID;
        var owner=activeAccount(scope,account);
        if(device!=null)linked(device,account);
        var record=new MaintenanceRecord();record.setOrganisation(owner);record.setDevice(device);
        record.setCreatedBy(users.findById(scope.userId()).orElseThrow(()->new UnauthorizedException("Account unavailable")));
        apply(record,request,device);var saved=records.saveAndFlush(record);audit.maintenance(scope.userId(),saved.getId(),account,"CREATE");events.publishEvent(new FleetRecordsChanged());return saved;
    }
    @Transactional public MaintenanceRecord update(UUID id,MaintenanceRequest request){
        validate(request);var scope=scopes.resolve(PlatformCapability.DEVICE_MANAGE);var record=owned(id,scope);
        UUID account=record.getOrganisation()==null?null:record.getOrganisation().getId();
        if(request.organisationId()!=null&&!request.organisationId().equals(account))throw new BadRequestException("A work order cannot move between accounts");
        if(account!=null)activeAccount(scope,account);
        var device=request.deviceId()==null?null:devices.require(request.deviceId(),PlatformCapability.DEVICE_READ);
        if(device!=null)linked(device,account);
        record.setDevice(device);apply(record,request,device);var saved=records.saveAndFlush(record);audit.maintenance(scope.userId(),saved.getId(),account,"UPDATE");events.publishEvent(new FleetRecordsChanged());return saved;
    }
    @Transactional public void delete(UUID id){
        var scope=scopes.resolve(PlatformCapability.DEVICE_MANAGE);var record=owned(id,scope);
        if(record.getOrganisation()!=null)activeAccount(scope,record.getOrganisation().getId());
        records.delete(record);records.flush();audit.maintenance(scope.userId(),id,record.getOrganisation()==null?null:record.getOrganisation().getId(),"DELETE");events.publishEvent(new FleetRecordsChanged());
    }
    private MaintenanceRecord owned(UUID id,AccountScopeResolver.Scope scope){
        var params=parameters(scope,null).addValue("id",id);
        if(jdbc.queryForList("SELECT m.id FROM maintenance_records m WHERE m.id=:id AND "+predicate()+" FOR UPDATE",params,UUID.class).isEmpty())throw new NotFoundException("Work order not found");
        return records.findById(id).orElseThrow(()->new NotFoundException("Work order not found"));
    }
    private OrganisationEntity activeAccount(AccountScopeResolver.Scope scope,UUID id){
        if(!scope.permits(id))throw new AccessDeniedException("Account is outside the permitted scope");
        accounts.lockById(tree.root(id)).orElseThrow(()->new NotFoundException("Account not found"));
        var account=accounts.findById(id).orElseThrow(()->new NotFoundException("Account not found"));
        if(!com.trackpro.security.AccountStatus.operational(account.getStatus())||!tree.active(id))throw new AccessDeniedException("Account or an ancestor is not active");
        return account;
    }
    private void linked(DeviceEntity device,UUID account){
        if(device.getOrganisation()==null||!device.getOrganisation().getId().equals(account))throw new BadRequestException("Choose a device in the work order account");
        licences.require(device.getId(),"maintenance");
    }
    private void apply(MaintenanceRecord record,MaintenanceRequest request,DeviceEntity device){
        record.setTask(request.task().trim());record.setStatus(request.status()==null?(record.getStatus()==null?"PENDING":record.getStatus()):request.status());
        record.setVehiclePlate(request.vehiclePlate()==null||request.vehiclePlate().isBlank()?device==null?null:device.getVehiclePlate():request.vehiclePlate().trim());
        record.setDueDate(request.dueDate());record.setCost(request.cost());record.setNotes(request.notes()==null?null:request.notes().trim());
        if(Set.of("DONE","COMPLETED").contains(record.getStatus())){if(record.getCompletedAt()==null)record.setCompletedAt(Instant.now());}else record.setCompletedAt(null);
    }
    private void validate(MaintenanceRequest request){
        if(request.task()==null||request.task().isBlank()||request.task().length()>200)throw new BadRequestException("Task is required (maximum 200 characters)");
        if(request.status()!=null&&!STATUSES.contains(request.status()))throw new BadRequestException("Choose a valid work order status");
        if(request.vehiclePlate()!=null&&request.vehiclePlate().length()>32)throw new BadRequestException("Vehicle registration must be at most 32 characters");
        if(request.notes()!=null&&request.notes().length()>4000)throw new BadRequestException("Notes must be at most 4000 characters");
        if(request.cost()!=null&&(request.cost().signum()<0||request.cost().scale()>2||request.cost().compareTo(new java.math.BigDecimal("9999999999.99"))>0))throw new BadRequestException("Cost must be non-negative, at most 9999999999.99, with at most two decimal places");
    }
}
