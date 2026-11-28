package com.trackpro.service;

import com.trackpro.exception.NotFoundException;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.CurrentUser;
import jakarta.transaction.Transactional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

/**
 * Single service covering all fleet sub-modules:
 * maintenance, expenses, documents, vendors, consigners, elock, tyres.
 *
 * Org-scoping: each record is associated with the current user's organisation.
 * Users without an organisation can still create records (org is null — personal/unassigned).
 */
@Service
public class FleetService {

    private final UserRepository        userRepo;
    private final OrganisationRepository orgRepo;
    private final DeviceRepository      deviceRepo;
    private final MaintenanceRepository maintenanceRepo;
    private final ExpenseRepository     expenseRepo;
    private final DocumentRepository    documentRepo;
    private final VendorRepository      vendorRepo;
    private final ConsignerRepository   consignerRepo;
    private final ElockRepository       elockRepo;
    private final TyreRepository        tyreRepo;
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher events;
    @org.springframework.beans.factory.annotation.Autowired
    private com.trackpro.security.DeviceScope accountScopes;
    /**
     * Accounts explicitly selected for a ledger list, validated through the shared account scope: every id must be
     * readable by the caller or the request is refused. Null means no selection (the caller's default ledger).
     */
    private java.util.Set<UUID> selectedAccounts(java.util.List<UUID> requested){
        if(requested==null)return null;
        if(accountScopes==null)throw new IllegalStateException("Account scope is unavailable");
        return accountScopes.resolve(requested).accounts();
    }
    private static <T> Page<T> selectedPage(java.util.Set<UUID> accounts,Pageable pageable,java.util.function.Function<java.util.Set<UUID>,Page<T>> query){
        return accounts.isEmpty()?Page.empty(pageable):query.apply(accounts);
    }
    /**
     * Text search over a ledger with the same account scope as the unsearched lists: selected accounts, root (all),
     * the caller's account, or the caller's personal records (records with no account).
     */
    private <T> Page<T> searched(org.springframework.data.jpa.repository.JpaSpecificationExecutor<T> repo,java.util.List<UUID> organisationIds,String search,Pageable pageable,boolean activeOnly,boolean personalByCreator,String... fields){
        String needle="%"+search.trim().toLowerCase(java.util.Locale.ROOT).replace("\\","\\\\").replace("%","\\%").replace("_","\\_")+"%";
        org.springframework.data.jpa.domain.Specification<T> text=(root,query,cb)->cb.or(java.util.Arrays.stream(fields).map(f->cb.like(cb.lower(root.get(f)),needle,'\\')).toArray(jakarta.persistence.criteria.Predicate[]::new));
        org.springframework.data.jpa.domain.Specification<T> scope;
        var selected=selectedAccounts(organisationIds);
        if(selected!=null){
            if(selected.isEmpty())return Page.empty(pageable);
            scope=(root,query,cb)->root.get("organisation").get("id").in(selected);
        }else if(CurrentUser.isRoot())scope=(root,query,cb)->cb.conjunction();
        else{
            UUID orgId=currentOrgId();
            if(orgId!=null)scope=(root,query,cb)->cb.equal(root.get("organisation").get("id"),orgId);
            else if(personalByCreator)scope=(root,query,cb)->cb.and(cb.equal(root.get("createdBy").get("id"),CurrentUser.userId()),cb.isNull(root.get("organisation")));
            else return Page.empty(pageable);
        }
        var spec=scope.and(text);
        if(activeOnly)spec=spec.and((root,query,cb)->cb.isTrue(root.get("active")));
        return repo.findAll(spec,pageable);
    }
    private void maintenanceChanged(){if(events!=null)events.publishEvent(new FleetRecordsChanged());}

    public FleetService(
            UserRepository userRepo,
            OrganisationRepository orgRepo,
            DeviceRepository deviceRepo,
            MaintenanceRepository maintenanceRepo,
            ExpenseRepository expenseRepo,
            DocumentRepository documentRepo,
            VendorRepository vendorRepo,
            ConsignerRepository consignerRepo,
            ElockRepository elockRepo,
            TyreRepository tyreRepo) {
        this.userRepo = userRepo;
        this.orgRepo = orgRepo;
        this.deviceRepo = deviceRepo;
        this.maintenanceRepo = maintenanceRepo;
        this.expenseRepo = expenseRepo;
        this.documentRepo = documentRepo;
        this.vendorRepo = vendorRepo;
        this.consignerRepo = consignerRepo;
        this.elockRepo = elockRepo;
        this.tyreRepo = tyreRepo;
    }

    // ── helpers ────────────────────────────────────────────────────

    private UserEntity currentUser() {
        return userRepo.findById(CurrentUser.userId())
                .orElseThrow(() -> new NotFoundException("User not found"));
    }

    private OrganisationEntity currentOrg(UserEntity u) {
        return u.getOrganisation();
    }

    private UUID currentOrgId() {
        var u = currentUser();
        var org = currentOrg(u);
        return org == null ? null : org.getId();
    }

    private DeviceEntity resolveDevice(UUID deviceId) {
        if (deviceId == null) return null;
        var user=currentUser();var orgId=user.getOrganisation()==null?new UUID(0,0):user.getOrganisation().getId();
        return (CurrentUser.isRoot()?deviceRepo.findById(deviceId):deviceRepo.findByIdAndOwnerOrOrganisation(deviceId,user.getId(),orgId)).orElseThrow(()->new NotFoundException("Device not found"));
    }
    private void requireOwned(OrganisationEntity organisation,UserEntity creator){var user=currentUser();if(CurrentUser.isRoot())return;if(organisation!=null&&user.getOrganisation()!=null&&organisation.getId().equals(user.getOrganisation().getId()))return;if(organisation==null&&creator!=null&&creator.getId().equals(user.getId()))return;throw new NotFoundException("Record not found");}

    // ── Maintenance ────────────────────────────────────────────────

    public Page<MaintenanceRecord> listMaintenance(Pageable pageable) {
        var user=currentUser();var orgId=user.getOrganisation()==null?null:user.getOrganisation().getId();
        if(CurrentUser.principal().roles().contains("SUPER_ADMIN"))return maintenanceRepo.findAll(pageable);
        if (orgId != null) return maintenanceRepo.findByOrganisationIdOrderByDueDateAsc(orgId, pageable);
        return maintenanceRepo.findByCreatedByIdAndOrganisationIsNullOrderByCreatedAtDesc(user.getId(),pageable);
    }

    @Transactional
    public MaintenanceRecord createMaintenance(MaintenanceRequest req) {
        requireMaintenanceWriter();validateMaintenance(req);
        var user = currentUser();
        var record = new MaintenanceRecord();
        record.setOrganisation(currentOrg(user));
        if(req.deviceId()!=null){var linked=CurrentUser.principal().roles().contains("SUPER_ADMIN")?deviceRepo.findById(req.deviceId()):deviceRepo.findByIdAndOwnerOrOrganisation(req.deviceId(),user.getId(),user.getOrganisation()==null?new UUID(0,0):user.getOrganisation().getId());record.setDevice(linked.orElseThrow(()->new NotFoundException("Device not found")));if(CurrentUser.principal().roles().contains("SUPER_ADMIN"))record.setOrganisation(record.getDevice().getOrganisation());}
        record.setVehiclePlate(req.vehiclePlate());
        record.setTask(req.task());
        record.setStatus(req.status() != null ? req.status() : "PENDING");
        record.setDueDate(req.dueDate());
        record.setCost(req.cost());
        record.setNotes(req.notes());
        record.setCreatedBy(user);
        if("DONE".equals(record.getStatus())||"COMPLETED".equals(record.getStatus()))record.setCompletedAt(java.time.Instant.now());
        var saved=maintenanceRepo.save(record);maintenanceChanged();return saved;
    }

    @Transactional
    public MaintenanceRecord updateMaintenance(UUID id, MaintenanceRequest req) {
        requireMaintenanceWriter();validateMaintenance(req);var record=ownedMaintenance(id);
        record.setTask(req.task());
        if (req.status() != null) record.setStatus(req.status());
        record.setDueDate(req.dueDate());
        record.setCost(req.cost());
        record.setNotes(req.notes());
        if (req.vehiclePlate() != null) record.setVehiclePlate(req.vehiclePlate());
        boolean completed="DONE".equals(record.getStatus())||"COMPLETED".equals(record.getStatus());if(completed&&record.getCompletedAt()==null)record.setCompletedAt(java.time.Instant.now());if(!completed)record.setCompletedAt(null);
        var saved=maintenanceRepo.save(record);maintenanceChanged();return saved;
    }

    @Transactional
    public void deleteMaintenance(UUID id) {
        requireMaintenanceWriter();maintenanceRepo.delete(ownedMaintenance(id));maintenanceChanged();
    }
    private void requireMaintenanceWriter(){if(CurrentUser.principal().roles().stream().noneMatch(java.util.List.of("SUPER_ADMIN","ADMIN","TENANT_ADMIN","FLEET_MANAGER")::contains))throw new org.springframework.security.access.AccessDeniedException("Your role cannot change maintenance records");}
    private MaintenanceRecord ownedMaintenance(UUID id){var record=maintenanceRepo.findById(id).orElseThrow(()->new NotFoundException("Record not found"));var user=currentUser();boolean allowed=CurrentUser.principal().roles().contains("SUPER_ADMIN")||record.getOrganisation()!=null&&user.getOrganisation()!=null&&record.getOrganisation().getId().equals(user.getOrganisation().getId())||record.getOrganisation()==null&&record.getCreatedBy()!=null&&record.getCreatedBy().getId().equals(user.getId());if(!allowed)throw new NotFoundException("Record not found");return record;}
    private void validateMaintenance(MaintenanceRequest req){if(req.task()==null||req.task().isBlank()||req.task().length()>200)throw new com.trackpro.exception.BadRequestException("Task is required (maximum 200 characters)");if(req.cost()!=null&&req.cost().signum()<0)throw new com.trackpro.exception.BadRequestException("Cost cannot be negative");if(req.status()!=null&&!java.util.List.of("PENDING","IN_PROGRESS","DONE","COMPLETED","OVERDUE","CANCELLED").contains(req.status()))throw new com.trackpro.exception.BadRequestException("Choose a valid work order status");}

    public record MaintenanceRequest(
            UUID deviceId, String vehiclePlate, String task, String status,
            java.time.LocalDate dueDate, java.math.BigDecimal cost, String notes, UUID organisationId) {
        public MaintenanceRequest(UUID deviceId,String vehiclePlate,String task,String status,java.time.LocalDate dueDate,java.math.BigDecimal cost,String notes){this(deviceId,vehiclePlate,task,status,dueDate,cost,notes,null);}
    }

    // ── Expenses ───────────────────────────────────────────────────

    public Page<Expense> listExpenses(Pageable pageable) { return listExpenses(pageable,null); }
    public Page<Expense> listExpenses(Pageable pageable,java.util.List<UUID> organisationIds,String search) {
        if(search!=null&&!search.isBlank())return searched(expenseRepo,organisationIds,search,pageable,false,true,"vehiclePlate","category","description");
        return listExpenses(pageable,organisationIds);
    }
    public Page<Expense> listExpenses(Pageable pageable,java.util.List<UUID> organisationIds) {
        var selected=selectedAccounts(organisationIds);
        if(selected!=null)return selectedPage(selected,pageable,ids->expenseRepo.findByOrganisationIdInOrderByExpenseDateDesc(ids,pageable));
        if(CurrentUser.isRoot())return expenseRepo.findAll(pageable);
        var orgId = currentOrgId();
        if (orgId != null) return expenseRepo.findByOrganisationIdOrderByExpenseDateDesc(orgId, pageable);
        return expenseRepo.findByCreatedByIdAndOrganisationIsNullOrderByCreatedAtDesc(CurrentUser.userId(),pageable);
    }

    @Transactional
    public Expense createExpense(ExpenseRequest req) {
        requireMaintenanceWriter();if(req.amount()==null||req.amount().signum()<0)throw new com.trackpro.exception.BadRequestException("Enter a non-negative expense amount");
        var user = currentUser();
        var e = new Expense();
        e.setOrganisation(currentOrg(user));
        e.setDevice(resolveDevice(req.deviceId()));
        e.setVehiclePlate(req.vehiclePlate());
        e.setCategory(req.category() != null ? req.category() : "OTHER");
        e.setAmount(req.amount());
        e.setCurrency(req.currency() != null ? req.currency() : "USD");
        e.setDescription(req.description());
        e.setExpenseDate(req.expenseDate() != null ? req.expenseDate() : java.time.LocalDate.now());
        e.setCreatedBy(user);
        return expenseRepo.save(e);
    }

    @Transactional
    public void deleteExpense(UUID id) { requireMaintenanceWriter();var record=expenseRepo.findById(id).orElseThrow(()->new NotFoundException("Record not found"));requireOwned(record.getOrganisation(),record.getCreatedBy());expenseRepo.delete(record); }

    public record ExpenseRequest(
            UUID deviceId, String vehiclePlate, String category,
            java.math.BigDecimal amount, String currency,
            String description, java.time.LocalDate expenseDate) {}

    // ── Documents ──────────────────────────────────────────────────

    public Page<Document> listDocuments(Pageable pageable) { return listDocuments(pageable,null); }
    public Page<Document> listDocuments(Pageable pageable,java.util.List<UUID> organisationIds,String search) {
        if(search!=null&&!search.isBlank())return searched(documentRepo,organisationIds,search,pageable,false,true,"vehiclePlate","title","docType","status");
        return listDocuments(pageable,organisationIds);
    }
    public Page<Document> listDocuments(Pageable pageable,java.util.List<UUID> organisationIds) {
        var selected=selectedAccounts(organisationIds);
        if(selected!=null)return selectedPage(selected,pageable,ids->documentRepo.findByOrganisationIdInOrderByExpiryDateAsc(ids,pageable));
        if(CurrentUser.isRoot())return documentRepo.findAll(pageable);
        var orgId = currentOrgId();
        if (orgId != null) return documentRepo.findByOrganisationIdOrderByExpiryDateAsc(orgId, pageable);
        return documentRepo.findByCreatedByIdAndOrganisationIsNullOrderByCreatedAtDesc(CurrentUser.userId(),pageable);
    }

    @Transactional
    public Document createDocument(DocumentRequest req) {
        requireMaintenanceWriter();if(req.title()==null||req.title().isBlank()||req.title().length()>200)throw new com.trackpro.exception.BadRequestException("Document title is required (maximum 200 characters)");
        var user = currentUser();
        var d = new Document();
        d.setOrganisation(currentOrg(user));
        d.setDevice(resolveDevice(req.deviceId()));
        d.setVehiclePlate(req.vehiclePlate());
        d.setDocType(req.docType() != null ? req.docType() : "OTHER");
        d.setTitle(req.title());
        d.setFileUrl(req.fileUrl());
        d.setExpiryDate(req.expiryDate());
        // auto-compute status from expiry
        if (req.expiryDate() != null) {
            var today = java.time.LocalDate.now();
            if (req.expiryDate().isBefore(today)) d.setStatus("EXPIRED");
            else if (req.expiryDate().isBefore(today.plusDays(30))) d.setStatus("EXPIRING_SOON");
            else d.setStatus("VALID");
        }
        d.setCreatedBy(user);
        return documentRepo.save(d);
    }

    @Transactional
    public void deleteDocument(UUID id) { requireMaintenanceWriter();var record=documentRepo.findById(id).orElseThrow(()->new NotFoundException("Record not found"));requireOwned(record.getOrganisation(),record.getCreatedBy());documentRepo.delete(record); }

    public record DocumentRequest(
            UUID deviceId, String vehiclePlate, String docType,
            String title, String fileUrl, java.time.LocalDate expiryDate) {}

    // ── Vendors ────────────────────────────────────────────────────

    public Page<Vendor> listVendors(Pageable pageable) { return listVendors(pageable,null); }
    public Page<Vendor> listVendors(Pageable pageable,java.util.List<UUID> organisationIds,String search) {
        if(search!=null&&!search.isBlank())return searched(vendorRepo,organisationIds,search,pageable,true,true,"name","vendorType","contactName","contactPhone","contactEmail","address");
        return listVendors(pageable,organisationIds);
    }
    public Page<Vendor> listVendors(Pageable pageable,java.util.List<UUID> organisationIds) {
        var selected=selectedAccounts(organisationIds);
        if(selected!=null)return selectedPage(selected,pageable,ids->vendorRepo.findByOrganisationIdInAndActiveTrueOrderByNameAsc(ids,pageable));
        if(CurrentUser.isRoot())return vendorRepo.findAll(pageable);
        var orgId = currentOrgId();
        if (orgId != null) return vendorRepo.findByOrganisationIdAndActiveTrueOrderByNameAsc(orgId, pageable);
        return vendorRepo.findByCreatedByIdAndOrganisationIsNullOrderByNameAsc(CurrentUser.userId(),pageable);
    }

    @Transactional
    public Vendor createVendor(VendorRequest req) {
        requireMaintenanceWriter();if(req.name()==null||req.name().isBlank()||req.name().length()>200)throw new com.trackpro.exception.BadRequestException("Vendor name is required (maximum 200 characters)");
        var user = currentUser();
        var v = new Vendor();
        v.setOrganisation(currentOrg(user));
        v.setName(req.name());
        v.setVendorType(req.vendorType() != null ? req.vendorType() : "OTHER");
        v.setContactName(req.contactName());
        v.setContactPhone(req.contactPhone());
        v.setContactEmail(req.contactEmail());
        v.setAddress(req.address());
        v.setCreatedBy(user);
        return vendorRepo.save(v);
    }

    @Transactional
    public void deleteVendor(UUID id) { requireMaintenanceWriter();var record=vendorRepo.findById(id).orElseThrow(()->new NotFoundException("Record not found"));requireOwned(record.getOrganisation(),record.getCreatedBy());vendorRepo.delete(record); }

    public record VendorRequest(
            String name, String vendorType, String contactName,
            String contactPhone, String contactEmail, String address) {}

    // ── Consigners ─────────────────────────────────────────────────

    public Page<Consigner> listConsigners(Pageable pageable) { return listConsigners(pageable,null); }
    public Page<Consigner> listConsigners(Pageable pageable,java.util.List<UUID> organisationIds,String search) {
        if(search!=null&&!search.isBlank())return searched(consignerRepo,organisationIds,search,pageable,true,true,"name","consignerType","contactPhone","contactEmail","address");
        return listConsigners(pageable,organisationIds);
    }
    public Page<Consigner> listConsigners(Pageable pageable,java.util.List<UUID> organisationIds) {
        var selected=selectedAccounts(organisationIds);
        if(selected!=null)return selectedPage(selected,pageable,ids->consignerRepo.findByOrganisationIdInAndActiveTrueOrderByNameAsc(ids,pageable));
        if(CurrentUser.isRoot())return consignerRepo.findAll(pageable);
        var orgId = currentOrgId();
        if (orgId != null) return consignerRepo.findByOrganisationIdAndActiveTrueOrderByNameAsc(orgId, pageable);
        return consignerRepo.findByCreatedByIdAndOrganisationIsNullOrderByNameAsc(CurrentUser.userId(),pageable);
    }

    @Transactional
    public Consigner createConsigner(ConsignerRequest req) {
        requireMaintenanceWriter();if(req.name()==null||req.name().isBlank()||req.name().length()>200)throw new com.trackpro.exception.BadRequestException("Consigner name is required (maximum 200 characters)");
        var user = currentUser();
        var c = new Consigner();
        c.setOrganisation(currentOrg(user));
        c.setName(req.name());
        c.setConsignerType(req.consignerType() != null ? req.consignerType() : "CONSIGNOR");
        c.setContactPhone(req.contactPhone());
        c.setContactEmail(req.contactEmail());
        c.setAddress(req.address());
        c.setCreatedBy(user);
        return consignerRepo.save(c);
    }

    @Transactional
    public void deleteConsigner(UUID id) { requireMaintenanceWriter();var record=consignerRepo.findById(id).orElseThrow(()->new NotFoundException("Record not found"));requireOwned(record.getOrganisation(),record.getCreatedBy());consignerRepo.delete(record); }

    public record ConsignerRequest(
            String name, String consignerType,
            String contactPhone, String contactEmail, String address) {}

    // ── E-Lock ─────────────────────────────────────────────────────

    public Page<ElockDevice> listElocks(Pageable pageable) { return listElocks(pageable,null); }
    public Page<ElockDevice> listElocks(Pageable pageable,java.util.List<UUID> organisationIds,String search) {
        if(search!=null&&!search.isBlank())return searched(elockRepo,organisationIds,search,pageable,false,false,"lockSerial","status","notes");
        return listElocks(pageable,organisationIds);
    }
    public Page<ElockDevice> listElocks(Pageable pageable,java.util.List<UUID> organisationIds) {
        var selected=selectedAccounts(organisationIds);
        if(selected!=null)return selectedPage(selected,pageable,ids->elockRepo.findByOrganisationIdInOrderByCreatedAtDesc(ids,pageable));
        if(CurrentUser.isRoot())return elockRepo.findAll(pageable);
        var orgId = currentOrgId();
        if (orgId != null) return elockRepo.findByOrganisationIdOrderByCreatedAtDesc(orgId, pageable);
        return elockRepo.findPersonal(CurrentUser.userId(),pageable);
    }

    @Transactional
    public ElockDevice createElock(ElockRequest req) {
        requireMaintenanceWriter();if(req.lockSerial()==null||req.lockSerial().isBlank()||req.lockSerial().length()>100)throw new com.trackpro.exception.BadRequestException("Lock serial is required (maximum 100 characters)");if(req.deviceId()==null&&currentOrgId()==null&&!CurrentUser.isRoot())throw new com.trackpro.exception.BadRequestException("Link a device to a personal lock record");
        var user = currentUser();
        var e = new ElockDevice();
        e.setOrganisation(currentOrg(user));
        e.setDevice(resolveDevice(req.deviceId()));
        e.setLockSerial(req.lockSerial());
        e.setStatus(req.status() != null ? req.status() : "UNKNOWN");
        e.setNotes(req.notes());
        return elockRepo.save(e);
    }

    @Transactional
    public ElockDevice patchElockStatus(UUID id, String status) {
        requireMaintenanceWriter();if(!java.util.List.of("UNKNOWN","LOCKED","UNLOCKED","TAMPERED","OFFLINE").contains(status))throw new com.trackpro.exception.BadRequestException("Choose a valid lock status");
        var e = elockRepo.findById(id).orElseThrow(() -> new NotFoundException("E-lock not found"));
        ownedLock(e);
        e.setStatus(status);
        e.setLastEventAt(java.time.Instant.now());
        return elockRepo.save(e);
    }

    @Transactional
    public void deleteElock(UUID id) { requireMaintenanceWriter();var record=elockRepo.findById(id).orElseThrow(()->new NotFoundException("Record not found"));ownedLock(record);elockRepo.delete(record); }
    private void ownedLock(ElockDevice record){if(CurrentUser.isRoot())return;if(record.getOrganisation()!=null){requireOwned(record.getOrganisation(),null);return;}if(record.getDevice()==null)throw new NotFoundException("Record not found");resolveDevice(record.getDevice().getId());}

    public record ElockRequest(UUID deviceId, String lockSerial, String status, String notes) {}

    // ── Tyres ──────────────────────────────────────────────────────

    public Page<TyreRecord> listTyres(Pageable pageable) { return listTyres(pageable,null); }
    public Page<TyreRecord> listTyres(Pageable pageable,java.util.List<UUID> organisationIds,String search) {
        if(search!=null&&!search.isBlank())return searched(tyreRepo,organisationIds,search,pageable,false,true,"vehiclePlate","position","brand","serialNo","status","notes");
        return listTyres(pageable,organisationIds);
    }
    public Page<TyreRecord> listTyres(Pageable pageable,java.util.List<UUID> organisationIds) {
        var selected=selectedAccounts(organisationIds);
        if(selected!=null)return selectedPage(selected,pageable,ids->tyreRepo.findByOrganisationIdInOrderByCreatedAtDesc(ids,pageable));
        if(CurrentUser.isRoot())return tyreRepo.findAll(pageable);
        var orgId = currentOrgId();
        if (orgId != null) return tyreRepo.findByOrganisationIdOrderByCreatedAtDesc(orgId, pageable);
        return tyreRepo.findByCreatedByIdAndOrganisationIsNullOrderByCreatedAtDesc(CurrentUser.userId(),pageable);
    }

    @Transactional
    public TyreRecord createTyre(TyreRequest req) {
        requireMaintenanceWriter();if(req.pressurePsi()!=null&&req.pressurePsi().signum()<0)throw new com.trackpro.exception.BadRequestException("Tyre pressure cannot be negative");
        var user = currentUser();
        var t = new TyreRecord();
        t.setOrganisation(currentOrg(user));
        t.setDevice(resolveDevice(req.deviceId()));
        t.setVehiclePlate(req.vehiclePlate());
        t.setPosition(req.position());
        t.setBrand(req.brand());
        t.setSerialNo(req.serialNo());
        t.setStatus(req.status() != null ? req.status() : "GOOD");
        t.setPressurePsi(req.pressurePsi());
        t.setInstalledAt(req.installedAt());
        t.setNextCheckDate(req.nextCheckDate());
        t.setNotes(req.notes());
        t.setCreatedBy(user);
        return tyreRepo.save(t);
    }

    @Transactional
    public void deleteTyre(UUID id) { requireMaintenanceWriter();var record=tyreRepo.findById(id).orElseThrow(()->new NotFoundException("Record not found"));requireOwned(record.getOrganisation(),record.getCreatedBy());tyreRepo.delete(record); }

    public record TyreRequest(
            UUID deviceId, String vehiclePlate, String position, String brand,
            String serialNo, String status, java.math.BigDecimal pressurePsi,
            java.time.LocalDate installedAt, java.time.LocalDate nextCheckDate, String notes) {}

    @Transactional public Vendor updateVendor(UUID id,VendorRequest req){
        requireMaintenanceWriter();var record=vendorRepo.findById(id).orElseThrow(()->new NotFoundException("Record not found"));requireOwned(record.getOrganisation(),record.getCreatedBy());requiredText(req.name(),"Vendor name",200);
        record.setName(req.name().trim());record.setVendorType(req.vendorType()==null?"OTHER":req.vendorType());record.setContactName(req.contactName());record.setContactPhone(req.contactPhone());record.setContactEmail(req.contactEmail());record.setAddress(req.address());return vendorRepo.save(record);
    }
    @Transactional public Expense updateExpense(UUID id,ExpenseRequest req){
        requireMaintenanceWriter();var record=expenseRepo.findById(id).orElseThrow(()->new NotFoundException("Record not found"));requireOwned(record.getOrganisation(),record.getCreatedBy());if(req.amount()==null||req.amount().signum()<0)throw new com.trackpro.exception.BadRequestException("Enter a non-negative expense amount");
        record.setDevice(resolveDevice(req.deviceId()));record.setVehiclePlate(req.vehiclePlate());record.setCategory(req.category()==null?"OTHER":req.category());record.setAmount(req.amount());record.setCurrency(req.currency()==null?"NGN":req.currency());record.setDescription(req.description());record.setExpenseDate(req.expenseDate()==null?java.time.LocalDate.now():req.expenseDate());return expenseRepo.save(record);
    }
    @Transactional public Document updateDocument(UUID id,DocumentRequest req){
        requireMaintenanceWriter();var record=documentRepo.findById(id).orElseThrow(()->new NotFoundException("Record not found"));requireOwned(record.getOrganisation(),record.getCreatedBy());requiredText(req.title(),"Document title",200);
        record.setDevice(resolveDevice(req.deviceId()));record.setVehiclePlate(req.vehiclePlate());record.setTitle(req.title().trim());record.setDocType(req.docType()==null?"OTHER":req.docType());record.setFileUrl(req.fileUrl());record.setExpiryDate(req.expiryDate());var today=java.time.LocalDate.now();record.setStatus(req.expiryDate()==null||!req.expiryDate().isBefore(today.plusDays(30))?"VALID":req.expiryDate().isBefore(today)?"EXPIRED":"EXPIRING_SOON");return documentRepo.save(record);
    }
    @Transactional public Consigner updateConsigner(UUID id,ConsignerRequest req){
        requireMaintenanceWriter();var record=consignerRepo.findById(id).orElseThrow(()->new NotFoundException("Record not found"));requireOwned(record.getOrganisation(),record.getCreatedBy());requiredText(req.name(),"Consigner name",200);
        record.setName(req.name().trim());record.setConsignerType(req.consignerType()==null?"CONSIGNOR":req.consignerType());record.setContactPhone(req.contactPhone());record.setContactEmail(req.contactEmail());record.setAddress(req.address());return consignerRepo.save(record);
    }
    @Transactional public ElockDevice updateElock(UUID id,ElockRequest req){
        requireMaintenanceWriter();var record=elockRepo.findById(id).orElseThrow(()->new NotFoundException("Record not found"));ownedLock(record);requiredText(req.lockSerial(),"Lock serial",100);if(req.deviceId()==null&&record.getOrganisation()==null&&!CurrentUser.isRoot())throw new com.trackpro.exception.BadRequestException("Link a device to a personal lock record");
        record.setDevice(resolveDevice(req.deviceId()));record.setLockSerial(req.lockSerial().trim());record.setNotes(req.notes());return elockRepo.save(record);
    }
    @Transactional public TyreRecord updateTyre(UUID id,TyreRequest req){
        requireMaintenanceWriter();var record=tyreRepo.findById(id).orElseThrow(()->new NotFoundException("Record not found"));requireOwned(record.getOrganisation(),record.getCreatedBy());if(req.pressurePsi()!=null&&req.pressurePsi().signum()<0)throw new com.trackpro.exception.BadRequestException("Tyre pressure cannot be negative");
        record.setDevice(resolveDevice(req.deviceId()));record.setVehiclePlate(req.vehiclePlate());record.setPosition(req.position());record.setBrand(req.brand());record.setSerialNo(req.serialNo());record.setStatus(req.status()==null?"GOOD":req.status());record.setPressurePsi(req.pressurePsi());record.setInstalledAt(req.installedAt());record.setNextCheckDate(req.nextCheckDate());record.setNotes(req.notes());return tyreRepo.save(record);
    }
    private void requiredText(String value,String label,int limit){if(value==null||value.isBlank()||value.length()>limit)throw new com.trackpro.exception.BadRequestException(label+" is required (maximum "+limit+" characters)");}
}
