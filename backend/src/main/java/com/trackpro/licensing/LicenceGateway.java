package com.trackpro.licensing;

import com.trackpro.exception.*;
import com.trackpro.model.RoleName;
import com.trackpro.repository.*;
import com.trackpro.security.*;
import com.trackpro.service.DefaultTenant;
import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Conserved seats, explicit account ownership and finite, non-restarting device time. */
@Service
@Transactional
public class LicenceGateway {
    private static final UUID NONE=new UUID(0,0);
    /** Automatic renewal never revives a seat that lapsed more than grace plus this margin ago. */
    public static final long RENEWAL_LAPSE_MARGIN_SECONDS=86400;
    private final NamedParameterJdbcTemplate jdbc;private final AccountScopeResolver scopes;private final AccountTree tree;
    private final OrganisationRepository accounts;private final UserRepository users;private final AuditTrail audit;
    public LicenceGateway(NamedParameterJdbcTemplate jdbc,AccountScopeResolver scopes,AccountTree tree,OrganisationRepository accounts,UserRepository users,AuditTrail audit){
        this.jdbc=jdbc;this.scopes=scopes;this.tree=tree;this.accounts=accounts;this.users=users;this.audit=audit;
    }
    public record Pack(UUID id,UUID organisationId,String organisationName,UUID sourcePackId,String plan,String planName,boolean revoked,long durationDays,long quantity,long available,long inUse,long expired,long exhausted,Instant createdAt){}
    public record Consumption(UUID slotId,UUID packId,UUID deviceId,UUID organisationId,String organisationName,String vehicle,String plan,String planName,Instant expiresAt,long remainingSeconds,String status,Instant accessUntil){
        @com.fasterxml.jackson.annotation.JsonProperty("id") public UUID id(){return slotId;}
    }
    public record EligibleDevice(UUID id,String name,String vehiclePlate,String imei){}
    public record Access(boolean canIssue,boolean canDistributeGlobally,Set<UUID> distributableAccountIds){}
    public Access access(){var scope=scopes.resolve(PlatformCapability.LICENCE_DISTRIBUTE);return new Access(root(),scope.global(),scope.accountIds());}
    private record LockedPack(UUID id,UUID account,UUID source,LicencePlan plan,long duration,boolean revoked){}
    public record InventoryRequest(String plan,UUID organisationId,int quantity,int durationDays){}
    private boolean root(){var user=users.findById(CurrentUser.userId()).orElseThrow(()->new UnauthorizedException("Account unavailable"));return user.isEnabled()&&com.trackpro.security.PlatformRoles.isSuperAdmin(user);}
    private void requireRoot(){if(!root())throw new AccessDeniedException("Only the protected root owner can issue or revoke inventory");}
    private void account(UUID id){var account=accounts.findById(id).orElseThrow(()->new NotFoundException("Account not found"));if(!AccountStatus.operational(account.getStatus())||!tree.active(id))throw new BadRequestException("Account or an ancestor is not active");}
    private AccountScopeResolver.Scope allowed(PlatformCapability capability,UUID account){var scope=scopes.resolve(capability);if(!scope.permits(account))throw new AccessDeniedException("Account is outside the permitted scope");return scope;}
    private MapSqlParameterSource parameters(AccountScopeResolver.Scope scope,UUID selected){
        if(selected!=null&&!scope.permits(selected))throw new AccessDeniedException("Selected account is outside the permitted scope");
        var ids=selected!=null?Set.of(selected):scope.accountIds();
        return new MapSqlParameterSource("globalScope",scope.global()&&selected==null).addValue("accountIds",ids.isEmpty()?Set.of(NONE):ids);
    }
    private LockedPack pack(UUID id){return jdbc.query("SELECT * FROM licence_packs WHERE id=:id FOR UPDATE",Map.of("id",id),
            (row,index)->new LockedPack(id,row.getObject("organisation_id",UUID.class),row.getObject("source_pack_id",UUID.class),LicencePlan.parse(row.getString("plan")),row.getLong("duration_seconds"),row.getBoolean("revoked")))
            .stream().findFirst().orElseThrow(()->new NotFoundException("Licence pack not found"));}
    /** Single lock order for every multi-pack path (assignment, renewal, revocation): pack ids ascending. */
    private void lockPacks(Collection<UUID> ids){
        var distinct=new TreeSet<UUID>();for(var id:ids)if(id!=null)distinct.add(id);if(distinct.isEmpty())return;
        jdbc.queryForList("SELECT id FROM licence_packs WHERE id IN (:ids) ORDER BY id FOR UPDATE",Map.of("ids",distinct),UUID.class);
    }
    private UUID currentPack(UUID deviceId){return jdbc.queryForList("SELECT pack_id FROM licence_slots WHERE device_id=:id",Map.of("id",deviceId),UUID.class).stream().findFirst().orElse(null);}
    private UUID insertPack(UUID account,UUID source,LicencePlan plan,long duration){
        UUID id=UUID.randomUUID();jdbc.update("INSERT INTO licence_packs(id,organisation_id,source_pack_id,plan,duration_seconds,revoked,created_by,created_at) VALUES(:id,:account,:source,:plan,:duration,false,:actor,:now)",
            new MapSqlParameterSource("id",id).addValue("account",account).addValue("source",source).addValue("plan",plan.name()).addValue("duration",duration).addValue("actor",CurrentUser.userId()).addValue("now",LicenceTime.bind(Instant.now())));return id;
    }
    public UUID issue(InventoryRequest request){
        requireRoot();var plan=LicencePlan.parse(request.plan());
        if(request.quantity()<1||request.quantity()>1000||request.durationDays()<1||request.durationDays()>3660)throw new BadRequestException("Choose 1–1000 seats and 1–3660 days");
        UUID owner=request.organisationId()==null?DefaultTenant.ID:request.organisationId();account(owner);
        long duration=Math.multiplyExact((long)request.durationDays(),86400L);UUID id=insertPack(owner,null,plan,duration);
        for(int index=0;index<request.quantity();index++)jdbc.update("INSERT INTO licence_slots(id,pack_id,mint_pack_id,remaining_seconds) VALUES(:id,:pack,:pack,:duration)",Map.of("id",UUID.randomUUID(),"pack",id,"duration",duration));
        audit.licence(AuditTrail.Event.LICENCE_ISSUED,CurrentUser.userId(),id,owner,null,request.quantity());return id;
    }
    public UUID delegate(UUID sourceId,UUID target,int quantity){
        if(target==null||quantity<1||quantity>1000)throw new BadRequestException("Choose a target account and 1–1000 seats");
        var source=pack(sourceId);allowed(PlatformCapability.LICENCE_DISTRIBUTE,source.account());account(target);
        if(source.revoked())throw new BadRequestException("Revoked inventory cannot be delegated");
        if(source.account().equals(target))throw new BadRequestException("Choose a different descendant account");
        // Even root may only move a tenant's stock down that tenant's own branch; only platform inventory is distributable anywhere.
        boolean platformInventory=root()&&DefaultTenant.ID.equals(source.account());
        if(!platformInventory&&!tree.subtree(source.account()).contains(target))throw new AccessDeniedException("Delegate only to a descendant of the source account");
        UUID ancestor=source.source();int depth=0;while(ancestor!=null){if(++depth>=32)throw new BadRequestException("Licence delegation chain is too deep");var parent=jdbc.queryForMap("SELECT source_pack_id,revoked FROM licence_packs WHERE id=:id",Map.of("id",ancestor));if(Boolean.TRUE.equals(parent.get("revoked")))throw new BadRequestException("Source inventory is revoked");ancestor=(UUID)parent.get("source_pack_id");}
        var slots=jdbc.queryForList("SELECT id FROM licence_slots WHERE pack_id=:pack AND device_id IS NULL AND remaining_seconds>0 ORDER BY remaining_seconds,id LIMIT :quantity FOR UPDATE",Map.of("pack",sourceId,"quantity",quantity),UUID.class);
        if(slots.size()!=quantity)throw new BadRequestException("Not enough available seats");
        UUID child=insertPack(target,sourceId,source.plan(),source.duration());
        jdbc.update("UPDATE licence_slots SET pack_id=:child WHERE id IN (:ids)",Map.of("child",child,"ids",slots));
        audit.licence(AuditTrail.Event.LICENCE_DELEGATED,CurrentUser.userId(),sourceId,source.account(),child,quantity);return child;
    }
    public Consumption assign(UUID packId,UUID deviceId,boolean renew){
        return assignFor(packId,deviceId,renew,CurrentUser.userId(),false);
    }
    private Consumption assignFor(UUID packId,UUID deviceId,boolean renew,UUID actor,boolean automatic){
        var device=jdbc.query("SELECT organisation_id FROM devices WHERE id=:id FOR UPDATE",Map.of("id",deviceId),(row,index)->row.getObject(1,UUID.class)).stream().findFirst().orElseThrow(()->new NotFoundException("Device not found"));
        if(automatic){
            if(!scopes.forVerifiedActor(actor,PlatformCapability.DEVICE_MANAGE).permits(device)||!scopes.forVerifiedActor(actor,PlatformCapability.LICENCE_DISTRIBUTE).permits(device))throw new AccessDeniedException("Renewal authority changed");
        }else{allowed(PlatformCapability.DEVICE_MANAGE,device);allowed(PlatformCapability.LICENCE_DISTRIBUTE,device);}
        account(device);
        // The device row lock (above) serialises this device's seat; packs are then locked in id order.
        lockPacks(Arrays.asList(packId,currentPack(deviceId)));
        var source=pack(packId);if(source.revoked()||!source.account().equals(device))throw new BadRequestException("Choose active inventory owned by the device account");
        jdbc.queryForList("SELECT id FROM licence_slots WHERE device_id=:id FOR UPDATE",Map.of("id",deviceId),UUID.class);
        var existing=jdbc.queryForList("SELECT s.*,p.plan,p.revoked,p.organisation_id FROM licence_slots s JOIN licence_packs p ON p.id=s.pack_id WHERE s.device_id=:id",Map.of("id",deviceId));
        Instant now=Instant.now(),base=now;
        if(!existing.isEmpty()){
            var previous=existing.get(0);
            if(!device.equals(previous.get("organisation_id")))throw new BadRequestException("Release the previous account's seat before transferring this device");
            if(!renew){if(packId.equals(previous.get("pack_id")))return consumption(deviceId);throw new BadRequestException("Release the existing seat or use Renew");}
            if(!source.plan().name().equals(previous.get("plan")))throw new BadRequestException("Renewal must use the same plan; release explicitly before changing plans");
            Instant expiry=instant(previous.get("expires_at"));if(!Boolean.TRUE.equals(previous.get("revoked"))&&expiry!=null&&expiry.isAfter(now))base=expiry;
        }else if(renew)throw new BadRequestException("Device has no existing licence to renew");
        var available=jdbc.queryForList("SELECT id,remaining_seconds FROM licence_slots WHERE pack_id=:pack AND device_id IS NULL AND remaining_seconds>0"+(automatic?" AND remaining_seconds="+source.duration():"")+" ORDER BY remaining_seconds,id LIMIT 1 FOR UPDATE",Map.of("pack",packId));
        if(available.isEmpty())throw new BadRequestException("No available seat in this pack");
        if(!existing.isEmpty())jdbc.update("UPDATE licence_slots SET device_id=NULL,expires_at=NULL,assigned_at=NULL,remaining_seconds=0 WHERE id=:id",Map.of("id",existing.get(0).get("id")));
        var slot=available.get(0);Instant end=base.plusSeconds(((Number)slot.get("remaining_seconds")).longValue());
        jdbc.update("UPDATE licence_slots SET device_id=:device,expires_at=:end,assigned_at=:now WHERE id=:id",Map.of("device",deviceId,"end",LicenceTime.bind(end),"now",LicenceTime.bind(now),"id",slot.get("id")));
        audit.licence(renew?AuditTrail.Event.LICENCE_RENEWED:AuditTrail.Event.LICENCE_ASSIGNED,actor,(UUID)slot.get("id"),device,deviceId,1);return consumption(deviceId);
    }
    /**
     * Renews one due seat from conserved same-plan stock. Lock order: device row, then every
     * involved pack by ascending id, then slot rows, so crossed renewals cannot deadlock.
     * The caller commits the attempt marker separately (see LicenceLifecycle).
     */
    public boolean renewAutomatically(UUID deviceId,Instant expectedExpiry){
        var owners=jdbc.query("SELECT organisation_id FROM devices WHERE id=:id FOR UPDATE",Map.of("id",deviceId),(r,n)->r.getObject(1,UUID.class));
        if(owners.isEmpty()||owners.get(0)==null)return false;UUID owner=owners.get(0);
        var preview=jdbc.queryForList("SELECT s.pack_id,p.plan FROM licence_slots s JOIN licence_packs p ON p.id=s.pack_id WHERE s.device_id=:id",Map.of("id",deviceId));
        if(preview.isEmpty())return false;
        UUID currentPack=(UUID)preview.get(0).get("pack_id");String plan=String.valueOf(preview.get(0).get("plan"));
        UUID candidate=stock(owner,plan);
        lockPacks(Arrays.asList(currentPack,candidate));
        jdbc.queryForList("SELECT id FROM licence_slots WHERE device_id=:id FOR UPDATE",Map.of("id",deviceId),UUID.class);
        var current=jdbc.queryForList("SELECT s.id,s.pack_id,s.expires_at,p.plan,p.revoked,p.organisation_id,p.duration_seconds FROM licence_slots s JOIN licence_packs p ON p.id=s.pack_id WHERE s.device_id=:id",Map.of("id",deviceId));
        if(current.isEmpty())return false;var seat=current.get(0);
        if(!currentPack.equals(seat.get("pack_id"))||!Objects.equals(instant(seat.get("expires_at")),expectedExpiry))return false;
        var settings=jdbc.queryForList("SELECT * FROM licence_policies WHERE organisation_id=:id FOR UPDATE",Map.of("id",owner));
        if(settings.isEmpty()||!Boolean.TRUE.equals(settings.get(0).get("auto_renew"))||Boolean.TRUE.equals(seat.get("revoked"))||!owner.equals(seat.get("organisation_id")))return false;
        var policy=settings.get(0);UUID approver=(UUID)policy.get("authorised_by");if(approver==null)return false;
        Instant now=Instant.now();
        if(expectedExpiry.isBefore(now.minusSeconds(lapseLimitSeconds(((Number)policy.get("grace_days")).intValue()))))return false;
        var actor=users.findById(approver).orElse(null);
        // Current roles and scope are re-checked below; a password change by the approver does not silently stop renewals.
        if(actor==null||!actor.isEnabled())return false;
        if(!scopes.forVerifiedActor(actor.getId(),PlatformCapability.LICENCE_DISTRIBUTE).permits(owner)||!scopes.forVerifiedActor(actor.getId(),PlatformCapability.DEVICE_MANAGE).permits(owner))return false;
        if(!tree.active(owner))return false;
        long lead=Math.min(((Number)policy.get("lead_days")).longValue()*86400,((Number)seat.get("duration_seconds")).longValue()/2);
        if(expectedExpiry.isAfter(now.plusSeconds(lead)))return false;
        // Re-check under the pack locks: the unlocked choice may have been spent or revoked meanwhile.
        if(candidate==null||!candidate.equals(stock(owner,plan)))return false;
        assignFor(candidate,deviceId,true,actor.getId(),true);return true;
    }
    public static long lapseLimitSeconds(int graceDays){return graceDays*86400L+RENEWAL_LAPSE_MARGIN_SECONDS;}
    private UUID stock(UUID owner,String plan){
        return jdbc.queryForList("""
          SELECT p.id FROM licence_packs p WHERE p.organisation_id=:owner AND p.plan=:plan AND p.revoked=false
            AND EXISTS(SELECT 1 FROM licence_slots s WHERE s.pack_id=p.id AND s.device_id IS NULL AND s.remaining_seconds=p.duration_seconds AND s.remaining_seconds>0)
          ORDER BY p.created_at,p.id LIMIT 1
          """,Map.of("owner",owner,"plan",plan),UUID.class).stream().findFirst().orElse(null);
    }
    /** The plan of the device's current seat, if it holds one. */
    public java.util.Optional<String> currentPlan(UUID deviceId){
        return jdbc.queryForList("SELECT p.plan FROM licence_slots s JOIN licence_packs p ON p.id=s.pack_id WHERE s.device_id=:id",Map.of("id",deviceId),String.class).stream().findFirst();
    }
    /** An unrevoked pack held by the account with at least one free seat of the plan; packs with the most stock first. */
    public java.util.Optional<UUID> availablePack(UUID accountId,String plan){
        return jdbc.queryForList("""
            SELECT p.id FROM licence_packs p WHERE p.organisation_id=:account AND p.plan=:plan AND p.revoked=false
              AND EXISTS(SELECT 1 FROM licence_slots s WHERE s.pack_id=p.id AND s.device_id IS NULL AND s.remaining_seconds>0)
            ORDER BY (SELECT count(*) FROM licence_slots s WHERE s.pack_id=p.id AND s.device_id IS NULL AND s.remaining_seconds>0) DESC,p.id
            """,Map.of("account",accountId,"plan",plan),UUID.class).stream().findFirst();
    }
    public void release(UUID deviceId){
        var owner=jdbc.query("SELECT organisation_id FROM devices WHERE id=:id FOR UPDATE",Map.of("id",deviceId),(row,index)->row.getObject(1,UUID.class)).stream().findFirst().orElseThrow(()->new NotFoundException("Device not found"));
        allowed(PlatformCapability.DEVICE_MANAGE,owner);allowed(PlatformCapability.LICENCE_DISTRIBUTE,owner);
        // Only the slot row is locked: releasing several devices in one transaction must not take pack locks out of order.
        jdbc.queryForList("SELECT id FROM licence_slots WHERE device_id=:id FOR UPDATE",Map.of("id",deviceId),UUID.class);
        var rows=jdbc.queryForList("SELECT s.*,p.revoked FROM licence_slots s JOIN licence_packs p ON p.id=s.pack_id WHERE s.device_id=:id",Map.of("id",deviceId));
        if(rows.isEmpty())return;var slot=rows.get(0);long remaining=Boolean.TRUE.equals(slot.get("revoked"))?0:Math.max(0,Duration.between(Instant.now(),instant(slot.get("expires_at"))).getSeconds());
        jdbc.update("UPDATE licence_slots SET device_id=NULL,expires_at=NULL,assigned_at=NULL,remaining_seconds=:remaining WHERE id=:id",Map.of("remaining",remaining,"id",slot.get("id")));
        audit.licence(AuditTrail.Event.LICENCE_RELEASED,CurrentUser.userId(),(UUID)slot.get("id"),owner,deviceId,1);
    }
    public void revoke(UUID id){
        requireRoot();var source=pack(id);
        // Lock the whole delegated tree in ascending id order. A delegation committing meanwhile holds
        // its source pack lock, so the next pass sees its child and locks it too.
        Set<UUID> locked=new TreeSet<>(Set.of(id));
        for(int pass=0;;pass++){
            if(pass>32)throw new BadRequestException("Inventory tree is changing; retry revocation");
            var found=descendants(id);var missing=new TreeSet<>(found);missing.removeAll(locked);
            if(missing.isEmpty())break;
            lockPacks(missing);locked.addAll(missing);
        }
        jdbc.update("UPDATE licence_packs SET revoked=true WHERE id IN (:ids)",Map.of("ids",locked));
        audit.licence(AuditTrail.Event.LICENCE_REVOKED,CurrentUser.userId(),id,source.account(),null,0);
    }
    private Set<UUID> descendants(UUID id){
        var ids=new TreeSet<UUID>();ids.add(id);List<UUID> frontier=List.of(id);
        for(int depth=0;!frontier.isEmpty();depth++){
            if(depth>32||ids.size()>10000)throw new BadRequestException("Inventory tree exceeds safety limit");
            var children=jdbc.queryForList("SELECT id FROM licence_packs WHERE source_pack_id IN (:ids) ORDER BY id",Map.of("ids",frontier),UUID.class);
            for(var child:children)if(!ids.add(child))throw new IllegalStateException("Inventory tree contains a cycle");frontier=children;
        }
        return ids;
    }
    @Transactional(readOnly=true)
    public Page<Pack> inventory(UUID selected,int page,int size,String search){
        return inventory(selected,page,size,search,"");
    }
    @Transactional(readOnly=true)
    public Page<Pack> inventory(UUID selected,int page,int size,String search,String sort){
        var params=parameters(scopes.resolve(PlatformCapability.LICENCE_READ),selected);bounds(page,size,search);
        params.addValue("search","%"+search.toLowerCase(Locale.ROOT)+"%").addValue("size",size).addValue("offset",Math.multiplyExact(page,size)).addValue("now",LicenceTime.bind(Instant.now()));
        String where=" FROM licence_packs p JOIN organisations o ON o.id=p.organisation_id WHERE (:globalScope=true OR p.organisation_id IN (:accountIds)) AND (lower(o.name) LIKE :search OR lower(p.plan) LIKE :search) ";
        long count=jdbc.queryForObject("SELECT count(*)"+where,params,Long.class);
        var rows=jdbc.query("""
            SELECT p.*,o.name AS account_name,
            (SELECT count(*) FROM licence_slots s WHERE s.pack_id=p.id) AS quantity,
            (SELECT count(*) FROM licence_slots s WHERE s.pack_id=p.id AND s.device_id IS NULL AND s.remaining_seconds>0) AS available,
            (SELECT count(*) FROM licence_slots s WHERE s.pack_id=p.id AND s.device_id IS NOT NULL AND ACCESS_UNTIL>:now) AS in_use,
            (SELECT count(*) FROM licence_slots s WHERE s.pack_id=p.id AND s.device_id IS NOT NULL AND ACCESS_UNTIL<=:now) AS expired,
            (SELECT count(*) FROM licence_slots s WHERE s.pack_id=p.id AND s.device_id IS NULL AND s.remaining_seconds=0) AS exhausted
            """.replace("ACCESS_UNTIL",LicenceExpirySql.ACCESS_UNTIL)+where+" ORDER BY "+order(sort,false)+",p.id LIMIT :size OFFSET :offset",params,(row,index)->{
                var plan=LicencePlan.parse(row.getString("plan"));boolean revoked=row.getBoolean("revoked");
                return new Pack(row.getObject("id",UUID.class),row.getObject("organisation_id",UUID.class),row.getString("account_name"),row.getObject("source_pack_id",UUID.class),plan.name(),plan.label(),revoked,row.getLong("duration_seconds")/86400,row.getLong("quantity"),revoked?0:row.getLong("available"),revoked?0:row.getLong("in_use"),row.getLong("expired"),row.getLong("exhausted"),row.getTimestamp("created_at").toInstant());
            });return new PageImpl<>(rows,PageRequest.of(page,size),count);
    }
    @Transactional(readOnly=true)
    public Page<Consumption> consumption(UUID selected,int page,int size,String search){
        return consumption(selected,page,size,search,"");
    }
    @Transactional(readOnly=true)
    public Page<Consumption> consumption(UUID selected,int page,int size,String search,String sort){
        var params=parameters(scopes.resolve(PlatformCapability.LICENCE_READ),selected);bounds(page,size,search);
        params.addValue("search","%"+search.toLowerCase(Locale.ROOT)+"%").addValue("size",size).addValue("offset",Math.multiplyExact(page,size));
        String where=" FROM licence_slots s JOIN licence_packs p ON p.id=s.pack_id JOIN devices d ON d.id=s.device_id JOIN organisations o ON o.id=p.organisation_id WHERE (:globalScope=true OR p.organisation_id IN (:accountIds)) AND (lower(d.name) LIKE :search OR lower(coalesce(d.vehicle_plate,'')) LIKE :search) ";
        long count=jdbc.queryForObject("SELECT count(*)"+where,params,Long.class);
        var rows=jdbc.query(consumptionSelect()+where+" ORDER BY "+order(sort,true)+",s.id LIMIT :size OFFSET :offset",params,(row,index)->mapConsumption(row));return new PageImpl<>(rows,PageRequest.of(page,size),count);
    }
    @Transactional(readOnly=true)
    public Page<EligibleDevice> devices(UUID selected,int page,int size,String search){
        if(selected==null)throw new BadRequestException("Select a tenant account");allowed(PlatformCapability.LICENCE_READ,selected);allowed(PlatformCapability.DEVICE_READ,selected);bounds(page,size,search);
        var params=new MapSqlParameterSource("account",selected).addValue("search","%"+search.toLowerCase(Locale.ROOT)+"%").addValue("size",size).addValue("offset",Math.multiplyExact(page,size));
        String where=" FROM devices WHERE organisation_id=:account AND archived_at IS NULL AND (lower(name) LIKE :search OR lower(coalesce(vehicle_plate,'')) LIKE :search OR lower(imei) LIKE :search)";
        long total=jdbc.queryForObject("SELECT count(*)"+where,params,Long.class);
        var rows=jdbc.query("SELECT id,name,vehicle_plate,imei"+where+" ORDER BY name,id LIMIT :size OFFSET :offset",params,(row,index)->new EligibleDevice(row.getObject("id",UUID.class),row.getString("name"),row.getString("vehicle_plate"),row.getString("imei")));
        return new PageImpl<>(rows,PageRequest.of(page,size),total);
    }
    private Consumption consumption(UUID device){return jdbc.query(consumptionSelect()+" FROM licence_slots s JOIN licence_packs p ON p.id=s.pack_id JOIN devices d ON d.id=s.device_id JOIN organisations o ON o.id=p.organisation_id WHERE s.device_id=:id",Map.of("id",device),(row,index)->mapConsumption(row)).stream().findFirst().orElseThrow(()->new NotFoundException("Device licence not found"));}
    private static String consumptionSelect(){return "SELECT s.*,p.organisation_id,p.plan,p.revoked,o.name AS account_name,coalesce(d.vehicle_plate,d.name) AS vehicle, "+LicenceExpirySql.ACCESS_UNTIL+" AS access_until ";}
    private static Consumption mapConsumption(ResultSet row)throws SQLException{
        var plan=LicencePlan.parse(row.getString("plan"));Instant now=Instant.now(),end=LicenceTime.read(row.getObject("expires_at")),accessUntil=LicenceTime.read(row.getObject("access_until"));
        long remaining=end==null?0:Math.max(0,Duration.between(now,end).getSeconds());
        String state=row.getBoolean("revoked")?"Revoked":end==null?"Invalid":end.isAfter(now)?"Active":accessUntil!=null&&accessUntil.isAfter(now)?"Grace":"Expired";
        return new Consumption(row.getObject("id",UUID.class),row.getObject("pack_id",UUID.class),row.getObject("device_id",UUID.class),row.getObject("organisation_id",UUID.class),row.getString("account_name"),row.getString("vehicle"),plan.name(),plan.label(),end,state.equals("Active")?remaining:0,state,accessUntil);
    }
    private static Instant instant(Object value){return LicenceTime.read(value);}
    private static String order(String sort,boolean consumption){
        if(sort==null||sort.isBlank())return consumption?"s.expires_at ASC":"p.created_at DESC";
        String[] parts=sort.split(",",-1);if(parts.length!=2||!Set.of("asc","desc").contains(parts[1].toLowerCase(Locale.ROOT)))throw new BadRequestException("Invalid sort order");
        String column=switch(parts[0]){
            case "organisationName"->"o.name";case "planName"->"p.plan";
            case "vehicle"->consumption?"vehicle":null;case "expiresAt","remainingSeconds"->consumption?"s.expires_at":null;
            case "status"->consumption?"CASE WHEN p.revoked THEN 2 WHEN s.expires_at<=CURRENT_TIMESTAMP THEN 1 ELSE 0 END":null;
            case "durationDays"->consumption?null:"p.duration_seconds";case "quantity","available","expired"->consumption?null:parts[0];
            case "inUse"->consumption?null:"in_use";case "revoked"->consumption?null:"p.revoked";case "createdAt"->consumption?null:"p.created_at";
            default->null;
        };
        if(column==null)throw new BadRequestException("Unknown sort column");return column+" "+parts[1].toUpperCase(Locale.ROOT)+" NULLS LAST";
    }
    private static void bounds(int page,int size,String search){if(page<0||page>100000||size<1||size>100||search==null||search.length()>200)throw new BadRequestException("Invalid list bounds");}
}
