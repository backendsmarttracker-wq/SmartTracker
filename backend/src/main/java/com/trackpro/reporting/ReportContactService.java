package com.trackpro.reporting;

import com.trackpro.exception.*;
import com.trackpro.model.OrganisationEntity;
import com.trackpro.model.RoleName;
import com.trackpro.model.UserEntity;
import com.trackpro.repository.OrganisationRepository;
import com.trackpro.security.AccountScopeResolver;
import com.trackpro.security.CurrentUser;
import com.trackpro.security.PlatformCapability;
import com.trackpro.service.WorkspaceAccessService;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Account address book for scheduled report recipients. Reading follows the caller's account scope (own account, or the
 * account subtree for administrators, everything for platform super admins); changing needs write access to the
 * scheduling workspace. A contact never moves between accounts.
 */
@Service
public class ReportContactService {
    public record Request(String name,String email,String company,String jobTitle,String phone,UUID organisationId,Long version) {}
    public record Row(UUID id,String name,String email,String company,String jobTitle,String phone,UUID organisationId,String organisationName,long version,Instant createdAt,Instant updatedAt) {}
    public record Suggestion(String type,UUID id,String name,String email,String detail,UUID organisationId) {}
    public record ImportFailure(int row,String email,String message) {}
    public record ImportResult(int created,int updated,List<ImportFailure> failed) {}
    private static final UUID NONE=new UUID(0,0);
    private static final List<String> MODULE_AREAS=List.of("reports","maintenance");
    private record Actor(UUID userId,boolean write,AccountScopeResolver.Scope scope,UUID ownAccount) {}

    private final ReportContactRepository contacts;private final OrganisationRepository organisations;private final WorkspaceAccessService access;private final AccountScopeResolver scopes;private final EntityManager entities;
    public ReportContactService(ReportContactRepository contacts,OrganisationRepository organisations,WorkspaceAccessService access,AccountScopeResolver scopes,EntityManager entities){this.contacts=contacts;this.organisations=organisations;this.access=access;this.scopes=scopes;this.entities=entities;}

    private Actor actor(String area,boolean write){
        if(!MODULE_AREAS.contains(area))throw new NotFoundException("Schedule workspace not found");
        var snapshot=access.snapshot(CurrentUser.userId()).orElseThrow(()->new UnauthorizedException("Account is not active"));
        String right=snapshot.moduleAccess().getOrDefault(area,"NONE");
        if(right.equals("NONE")||write&&!right.equals("WRITE"))throw new AccessDeniedException("Your role cannot "+(write?"change":"view")+" report contacts");
        var scope=scopes.resolve(PlatformCapability.DEVICE_READ);
        return new Actor(snapshot.userId(),right.equals("WRITE"),scope,scope.ownAccountId());
    }
    /** Accounts the request reads: the requested ones (each must be in scope) or everything in scope. */
    private Set<UUID> accounts(Actor actor,List<UUID> requested){
        if(requested==null||requested.isEmpty())return actor.scope().global()?null:actor.scope().accountIds();
        if(requested.size()>1000)throw new BadRequestException("Select at most 1000 accounts");
        for(var id:requested)if(id==null||!actor.scope().permits(id))throw new AccessDeniedException("Selected account is unavailable");
        return new LinkedHashSet<>(requested);
    }
    private ReportContactEntity owned(UUID id,Actor actor){
        var contact=contacts.findById(id).orElseThrow(()->new NotFoundException("Contact not found"));
        if(!actor.scope().permits(contact.organisationId))throw new NotFoundException("Contact not found");
        return contact;
    }

    @Transactional(readOnly=true)
    public Page<Row> list(String area,List<UUID> organisationIds,String search,int page,int size,String sort){
        var actor=actor(area,false);var accounts=accounts(actor,organisationIds);
        if(search!=null&&search.length()>200)throw new BadRequestException("Search is too long");
        String[] parts=(sort==null||sort.isBlank()?"name,asc":sort).split(",");
        String key=switch(parts[0]){case "name","email","company","jobTitle","phone","createdAt","updatedAt"->parts[0].equals("email")?"emailKey":parts[0];case "organisationName"->"organisationId";default->throw new BadRequestException("Unknown sort column");};
        var direction=parts.length>1&&parts[1].equalsIgnoreCase("desc")?Sort.Direction.DESC:Sort.Direction.ASC;
        var pageable=PageRequest.of(Math.max(0,page),Math.max(1,Math.min(100,size)),Sort.by(direction,key).and(Sort.by("id")));
        if(accounts!=null&&accounts.isEmpty())return Page.empty(pageable);
        var result=contacts.scoped(accounts==null,accounts==null?Set.of(NONE):accounts,pattern(search),pageable);
        var names=names(result.getContent().stream().map(contact->contact.organisationId).toList());
        return result.map(contact->row(contact,names));
    }
    @Transactional(readOnly=true)
    public Row get(String area,UUID id){var actor=actor(area,false);var contact=owned(id,actor);return row(contact,names(List.of(contact.organisationId)));}

    @Transactional
    public Row create(String area,Request request){
        var actor=actor(area,true);UUID account=request.organisationId()!=null?request.organisationId():actor.ownAccount();
        if(account==null)throw new BadRequestException("Choose the account this contact belongs to");
        if(!actor.scope().permits(account)||!organisations.existsById(account))throw new AccessDeniedException("Selected account is unavailable");
        var contact=new ReportContactEntity();contact.organisationId=account;contact.createdBy=actor.userId();apply(contact,request);
        return save(contact);
    }
    @Transactional
    public Row update(String area,UUID id,Request request){
        var actor=actor(area,true);var contact=owned(id,actor);
        if(request.version()!=null&&request.version()!=contact.version)throw new BadRequestException("This contact changed. Refresh it before saving again.");
        if(request.organisationId()!=null&&!request.organisationId().equals(contact.organisationId))throw new BadRequestException("A contact cannot move to another account");
        apply(contact,request);contact.updatedAt=Instant.now();return save(contact);
    }
    @Transactional
    public void delete(String area,UUID id){var actor=actor(area,true);contacts.delete(owned(id,actor));}

    /** Adds or updates up to 500 contacts in one account; each row is checked like a single save. */
    @Transactional
    public ImportResult importRows(String area,UUID organisationId,List<Map<String,String>> rows){
        var actor=actor(area,true);UUID account=organisationId!=null?organisationId:actor.ownAccount();
        if(account==null)throw new BadRequestException("Choose the account to import contacts into");
        if(!actor.scope().permits(account)||!organisations.existsById(account))throw new AccessDeniedException("Selected account is unavailable");
        if(rows==null||rows.isEmpty())throw new BadRequestException("The file has no contacts");
        if(rows.size()>500)throw new BadRequestException("Import at most 500 contacts at a time");
        int created=0,updated=0;var failed=new ArrayList<ImportFailure>();var seen=new HashSet<String>();
        for(int index=0;index<rows.size();index++){
            var row=rows.get(index)==null?Map.<String,String>of():rows.get(index);String email=Objects.toString(row.get("email"),"").trim();
            try{
                var request=new Request(Objects.toString(row.get("name"),"").trim().isEmpty()?email:row.get("name"),email,row.get("company"),row.get("jobTitle")!=null?row.get("jobTitle"):row.get("role"),row.get("phone"),account,null);
                validate(request);
                if(!seen.add(RecipientRules.key(email)))throw new BadRequestException("This email appears more than once in the file");
                var existing=contacts.findByOrganisationIdAndEmailKey(account,RecipientRules.key(email));
                var contact=existing.orElseGet(ReportContactEntity::new);
                if(existing.isEmpty()){contact.organisationId=account;contact.createdBy=actor.userId();created++;}else{contact.updatedAt=Instant.now();updated++;}
                apply(contact,request);contacts.save(contact);
            }catch(BadRequestException invalid){failed.add(new ImportFailure(index+2,email,invalid.getMessage()));}
        }
        contacts.flush();
        return new ImportResult(created,updated,failed);
    }

    /** Recipient search for the schedule form: platform users of the accounts plus saved contacts, by name or email. */
    @Transactional(readOnly=true)
    public List<Suggestion> suggestions(String area,List<UUID> organisationIds,String search,int limit){
        var actor=actor(area,false);var accounts=accounts(actor,organisationIds);int max=Math.max(1,Math.min(50,limit));
        if(search!=null&&search.length()>200)throw new BadRequestException("Search is too long");
        if(accounts!=null&&accounts.isEmpty())return List.of();
        String pattern=pattern(search);var result=new ArrayList<Suggestion>();var emails=new HashSet<String>();
        var users=entities.createQuery("select u from UserEntity u join fetch u.organisation o where u.enabled=true and (:global=true or o.id in :accounts)"
                +" and not exists (select r from u.roles r where r.name in :platform)"
                +" and (:search='' or lower(u.email) like :search escape '!' or lower(u.displayName) like :search escape '!') order by lower(u.displayName), u.id",UserEntity.class)
            .setParameter("global",accounts==null).setParameter("accounts",accounts==null?Set.of(NONE):accounts).setParameter("search",pattern)
            .setParameter("platform",List.of(RoleName.SUPER_ADMIN,RoleName.PLATFORM_SUPER_ADMIN,RoleName.PLATFORM_ADMIN)).setMaxResults(max).getResultList();
        for(var user:users)if(emails.add(RecipientRules.key(user.getEmail())))result.add(new Suggestion("USER",user.getId(),user.getDisplayName(),user.getEmail(),user.getOrganisation().getName(),user.getOrganisation().getId()));
        var saved=contacts.scoped(accounts==null,accounts==null?Set.of(NONE):accounts,pattern,PageRequest.of(0,max,Sort.by("name").and(Sort.by("id"))));
        var names=names(saved.getContent().stream().map(contact->contact.organisationId).toList());
        for(var contact:saved)if(emails.add(contact.emailKey)){String detail=String.join(" · ",java.util.stream.Stream.of(contact.jobTitle,contact.company,names.get(contact.organisationId)).filter(value->value!=null&&!value.isBlank()).toList());result.add(new Suggestion("CONTACT",contact.id,contact.name,contact.email,detail,contact.organisationId));}
        return result.size()>max*2?result.subList(0,max*2):result;
    }

    /** Names for known addresses (users first, then contacts) within the caller's scope; unknown addresses are left out. */
    @Transactional(readOnly=true)
    public List<Suggestion> resolve(String area,List<UUID> organisationIds,List<String> emails){
        var actor=actor(area,false);var accounts=accounts(actor,organisationIds);
        if(emails.size()>RecipientRules.MAX_TOTAL)throw new BadRequestException("Resolve at most "+RecipientRules.MAX_TOTAL+" addresses");
        var keys=emails.stream().filter(Objects::nonNull).map(RecipientRules::key).filter(value->!value.isEmpty()).distinct().toList();
        if(keys.isEmpty()||accounts!=null&&accounts.isEmpty())return List.of();
        var result=new ArrayList<Suggestion>();var found=new HashSet<String>();
        var users=entities.createQuery("select u from UserEntity u join fetch u.organisation o where u.enabled=true and (:global=true or o.id in :accounts) and lower(u.email) in :emails"
                +" and not exists (select r from u.roles r where r.name in :platform)",UserEntity.class)
            .setParameter("global",accounts==null).setParameter("accounts",accounts==null?Set.of(NONE):accounts).setParameter("emails",keys)
            .setParameter("platform",List.of(RoleName.SUPER_ADMIN,RoleName.PLATFORM_SUPER_ADMIN,RoleName.PLATFORM_ADMIN)).getResultList();
        for(var user:users)if(found.add(RecipientRules.key(user.getEmail())))result.add(new Suggestion("USER",user.getId(),user.getDisplayName(),user.getEmail(),user.getOrganisation().getName(),user.getOrganisation().getId()));
        for(var contact:contacts.resolve(accounts==null,accounts==null?Set.of(NONE):accounts,keys))if(found.add(contact.emailKey))result.add(new Suggestion("CONTACT",contact.id,contact.name,contact.email,contact.company,contact.organisationId));
        return result;
    }

    private void validate(Request request){
        if(request.name()==null||request.name().isBlank()||request.name().trim().length()>200)throw new BadRequestException("Contact name is required (maximum 200 characters)");
        if(request.email()==null||!RecipientRules.valid(request.email().trim()))throw new BadRequestException("Enter a valid email address");
        if(request.company()!=null&&request.company().trim().length()>200)throw new BadRequestException("Company must be at most 200 characters");
        if(request.jobTitle()!=null&&request.jobTitle().trim().length()>120)throw new BadRequestException("Role must be at most 120 characters");
        if(request.phone()!=null&&!request.phone().isBlank()&&!request.phone().trim().matches("^[+0-9 ().-]{3,40}$"))throw new BadRequestException("Enter a valid phone number");
    }
    private void apply(ReportContactEntity contact,Request request){
        validate(request);
        contact.name=request.name().trim();contact.email=request.email().trim();contact.emailKey=RecipientRules.key(contact.email);
        contact.company=blank(request.company());contact.jobTitle=blank(request.jobTitle());contact.phone=blank(request.phone());
    }
    private Row save(ReportContactEntity contact){
        var duplicate=contacts.findByOrganisationIdAndEmailKey(contact.organisationId,contact.emailKey);
        if(duplicate.isPresent()&&!duplicate.get().id.equals(contact.id))throw new BadRequestException("A contact with this email already exists in this account");
        try{contact=contacts.saveAndFlush(contact);}catch(DataIntegrityViolationException duplicateRace){throw new BadRequestException("A contact with this email already exists in this account");}
        return row(contact,names(List.of(contact.organisationId)));
    }
    private Row row(ReportContactEntity contact,Map<UUID,String> names){return new Row(contact.id,contact.name,contact.email,contact.company,contact.jobTitle,contact.phone,contact.organisationId,names.get(contact.organisationId),contact.version,contact.createdAt,contact.updatedAt);}
    private Map<UUID,String> names(Collection<UUID> ids){var result=new HashMap<UUID,String>();for(OrganisationEntity organisation:organisations.findAllById(new HashSet<>(ids)))result.put(organisation.getId(),organisation.getName());return result;}
    private static String blank(String value){return value==null||value.isBlank()?null:value.trim();}
    private static String pattern(String search){String value=search==null?"":search.trim().toLowerCase(Locale.ROOT);return value.isEmpty()?"":"%"+value.replace("!","!!").replace("%","!%").replace("_","!_")+"%";}
}
