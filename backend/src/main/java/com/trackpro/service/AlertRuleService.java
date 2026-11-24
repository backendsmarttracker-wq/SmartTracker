package com.trackpro.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.trackpro.alert.AlertType;
import com.trackpro.alert.config.AlertRuleCatalogue;
import com.trackpro.alert.dto.AlertRuleConditions;
import com.trackpro.alert.service.AlertRuleConfig;
import com.trackpro.dto.alert.AlertRuleDtos.*;
import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.NotFoundException;
import com.trackpro.model.AlertRuleEntity;
import com.trackpro.model.OrganisationEntity;
import com.trackpro.repository.AlertRuleRepository;
import com.trackpro.repository.OrganisationRepository;
import com.trackpro.security.*;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Account alert rules. Reads follow the fleet read scope (an admin sees its account tree); writes need the
 * device-management capability for the rule's account (account admins and fleet managers).
 */
@Service
public class AlertRuleService {
    private static final Set<String> CONDITION_KEYS = Set.of("speedKph", "minutes", "voltage", "percent", "geofenceIds", "placeIds", "schedule");
    private static final Set<String> SCHEDULE_KEYS = Set.of("days", "start", "end");

    private final AlertRuleRepository rules;
    private final OrganisationRepository accounts;
    private final AccountScopeResolver scopes;
    private final AccountTree tree;
    private final NamedParameterJdbcTemplate jdbc;
    private final AlertRuleConfig config;

    public AlertRuleService(AlertRuleRepository rules, OrganisationRepository accounts, AccountScopeResolver scopes,
                            AccountTree tree, NamedParameterJdbcTemplate jdbc, AlertRuleConfig config) {
        this.rules = rules; this.accounts = accounts; this.scopes = scopes; this.tree = tree; this.jdbc = jdbc; this.config = config;
    }

    public List<AlertRuleTypeDto> types() {
        return AlertRuleCatalogue.all().stream().map(info -> new AlertRuleTypeDto(info.type().name(), info.label(), info.category(),
                info.severity().name(), info.conditionFields(), info.defaults(), info.description())).toList();
    }

    @Transactional(readOnly = true)
    public List<AlertRuleDto> list(UUID organisationId, String type) {
        var scope = scopes.resolve(PlatformCapability.DEVICE_READ);
        if (type != null && !type.isBlank()) type(type);
        List<AlertRuleEntity> found;
        Collection<UUID> ids;
        if (organisationId != null) {
            if (!scope.permits(organisationId) || !accounts.existsById(organisationId)) throw new AccessDeniedException("Selected account is unavailable");
            ids = Set.of(organisationId);
        } else if (scope.global()) {
            ids = null;
        } else {
            ids = scope.accountIds();
            if (ids.isEmpty()) return List.of();
        }
        if (ids == null) {
            found = rules.findAll().stream().filter(rule -> type == null || type.isBlank() || rule.getType().equals(type))
                    .sorted(Comparator.comparing(AlertRuleEntity::getOrganisationId).thenComparing(AlertRuleEntity::getCreatedAt).thenComparing(AlertRuleEntity::getName)).toList();
        } else {
            found = type == null || type.isBlank()
                    ? rules.findByOrganisationIdInOrderByOrganisationIdAscCreatedAtAscNameAsc(ids)
                    : rules.findByOrganisationIdInAndTypeOrderByOrganisationIdAscCreatedAtAscNameAsc(ids, type);
        }
        return toDtos(found);
    }

    @Transactional
    public AlertRuleDto create(AlertRuleInput input) {
        var scope = scopes.resolve(PlatformCapability.DEVICE_MANAGE);
        UUID organisationId = input.organisationId() != null ? input.organisationId() : scope.ownAccountId();
        if (organisationId == null) throw new BadRequestException("organisationId is required: choose the account this rule belongs to");
        writable(scope, organisationId);
        var rule = new AlertRuleEntity();
        rule.setOrganisationId(organisationId);
        rule.setCreatedBy(scope.userId());
        apply(rule, input);
        rule = rules.saveAndFlush(rule);
        changed(organisationId);
        return toDtos(List.of(rule)).get(0);
    }

    @Transactional
    public AlertRuleDto update(UUID id, AlertRuleInput input) {
        var rule = writableRule(id);
        if (input.organisationId() != null && !input.organisationId().equals(rule.getOrganisationId()))
            throw new BadRequestException("organisationId cannot be changed; create the rule in the other account instead");
        apply(rule, input);
        rule = rules.saveAndFlush(rule);
        changed(rule.getOrganisationId());
        return toDtos(List.of(rule)).get(0);
    }

    @Transactional
    public AlertRuleDto setEnabled(UUID id, boolean enabled) {
        var rule = writableRule(id);
        rule.setEnabled(enabled);
        rule = rules.saveAndFlush(rule);
        changed(rule.getOrganisationId());
        return toDtos(List.of(rule)).get(0);
    }

    @Transactional
    public void delete(UUID id) {
        var rule = writableRule(id);
        rules.delete(rule);
        rules.flush();
        changed(rule.getOrganisationId());
    }

    private void changed(UUID organisationId) {
        config.invalidate(organisationId);
        CommittedEffects.run(() -> config.invalidate(organisationId));
    }

    private AlertRuleEntity writableRule(UUID id) {
        var rule = rules.findById(id).orElseThrow(() -> new NotFoundException("Alert rule not found"));
        if (!scopes.resolve(PlatformCapability.DEVICE_READ).permits(rule.getOrganisationId())) throw new NotFoundException("Alert rule not found");
        writable(scopes.resolve(PlatformCapability.DEVICE_MANAGE), rule.getOrganisationId());
        return rule;
    }

    private void writable(AccountScopeResolver.Scope scope, UUID organisationId) {
        if (!scope.permits(organisationId)) throw new AccessDeniedException("You cannot manage alert rules for this account");
        var account = accounts.findById(organisationId).orElseThrow(() -> new NotFoundException("Account not found"));
        if (!AccountStatus.operational(account.getStatus()) || !tree.active(organisationId))
            throw new AccessDeniedException("Selected account or an ancestor is not active");
    }

    private static AlertType type(String value) {
        try { return AlertType.valueOf(value.trim()); }
        catch (IllegalArgumentException | NullPointerException unknown) { throw new BadRequestException("type is not a known alert type: " + value); }
    }

    private void apply(AlertRuleEntity rule, AlertRuleInput input) {
        AlertType type = type(input.type());
        UUID organisationId = rule.getOrganisationId();
        String name = input.name().trim();
        if (name.isEmpty() || name.length() > 120) throw new BadRequestException("name must be 1 to 120 characters");
        var conditions = conditions(type, input.conditions(), organisationId);
        var vehicles = input.vehicleIds() == null ? List.<UUID>of() : List.copyOf(new LinkedHashSet<>(input.vehicleIds()));
        validateVehicles(type, organisationId, vehicles);
        var emails = new ArrayList<String>();
        if (input.emails() != null) for (String email : input.emails()) {
            String clean = email.trim().toLowerCase(Locale.ROOT);
            if (!clean.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) throw new BadRequestException("emails must contain valid email addresses: " + email);
            if (!emails.contains(clean)) emails.add(clean);
        }
        boolean notifyEmail = Boolean.TRUE.equals(input.notifyEmail());
        rule.setName(name);
        rule.setType(type.name());
        rule.setEnabled(input.enabled());
        rule.setConditions(conditions);
        rule.setVehicleIds(vehicles.stream().map(UUID::toString).toList());
        rule.setNotifyWeb(input.notifyWeb() == null || input.notifyWeb());
        rule.setNotifyEmail(notifyEmail);
        rule.setEmails(emails);
        rule.setCooldownMinutes(input.cooldownMinutes() == null ? 10 : input.cooldownMinutes());
    }

    private void validateVehicles(AlertType type, UUID organisationId, List<UUID> vehicles) {
        if (vehicles.isEmpty()) return;
        var rows = jdbc.queryForList("SELECT id,device_type FROM devices WHERE organisation_id=:org AND archived_at IS NULL AND id IN (:ids)",
                new MapSqlParameterSource("org", organisationId).addValue("ids", vehicles));
        if (rows.size() != vehicles.size()) throw new BadRequestException("vehicleIds contains vehicles that are not in this account");
        if (type == AlertType.DASHCAM_ALERT) {
            // Camera events come from the camera itself or a vehicle it is attached to.
            Integer usable = jdbc.queryForObject("SELECT count(*) FROM devices d WHERE d.id IN (:ids) AND (lower(d.device_type)='dashcam'"
                    + " OR EXISTS(SELECT 1 FROM devices c WHERE c.gateway_device_id=d.id AND lower(c.device_type)='dashcam'))",
                    new MapSqlParameterSource("ids", vehicles), Integer.class);
            if (usable == null || usable != vehicles.size())
                throw new BadRequestException("vehicleIds: dashcam alert rules can only target cameras or vehicles fitted with a camera");
        }
    }

    AlertRuleConditions conditions(AlertType type, JsonNode node, UUID organisationId) {
        var info = AlertRuleCatalogue.of(type);
        var defaults = info.defaults();
        if (node == null || node.isNull() || node.isMissingNode()) node = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        if (!node.isObject()) throw new BadRequestException("conditions must be an object");
        for (var names = node.fieldNames(); names.hasNext(); ) {
            String key = names.next();
            if (!CONDITION_KEYS.contains(key)) throw new BadRequestException("conditions." + key + " is not a supported condition");
        }
        var fields = info.conditionFields();
        Double speed = null, voltage = null, percent = null; Integer minutes = null;
        List<String> geofences = null, places = null; AlertRuleConditions.Schedule schedule = null;
        if (fields.contains("speedKph")) speed = number(node, "speedKph", 5, 300, defaults.speedKph());
        if (fields.contains("minutes")) {
            Double value = number(node, "minutes", 1, 1440, defaults.minutes() == null ? null : defaults.minutes().doubleValue());
            if (value != null && value != Math.rint(value)) throw new BadRequestException("conditions.minutes must be a whole number");
            minutes = value == null ? null : value.intValue();
        }
        if (fields.contains("voltage")) {
            boolean internal = type == AlertType.LOW_INTERNAL_BATTERY;
            voltage = number(node, "voltage", internal ? 2 : 5, internal ? 5 : 60, defaults.voltage());
        }
        if (fields.contains("percent")) percent = number(node, "percent", 1, 100, defaults.percent());
        if (fields.contains("geofenceIds")) geofences = ids(node, "geofenceIds", "geofences", organisationId);
        if (fields.contains("placeIds")) places = ids(node, "placeIds", "places", organisationId);
        if (fields.contains("schedule")) schedule = schedule(node.get("schedule"));
        return new AlertRuleConditions(speed, minutes, voltage, percent, geofences, places, schedule);
    }

    private static Double number(JsonNode node, String field, double min, double max, Double fallback) {
        var value = node.get(field);
        if (value == null || value.isNull()) return fallback;
        if (!value.isNumber() || !Double.isFinite(value.asDouble())) throw new BadRequestException("conditions." + field + " must be a number");
        double number = value.asDouble();
        if (number < min || number > max)
            throw new BadRequestException("conditions." + field + " must be between " + trim(min) + " and " + trim(max));
        return number;
    }

    private static String trim(double value) { return value == Math.rint(value) ? Long.toString((long) value) : Double.toString(value); }

    private List<String> ids(JsonNode node, String field, String table, UUID organisationId) {
        var value = node.get(field);
        if (value == null || value.isNull()) return List.of();
        if (!value.isArray()) throw new BadRequestException("conditions." + field + " must be a list of ids");
        if (value.size() > 1000) throw new BadRequestException("conditions." + field + " may list at most 1000 entries");
        var ids = new LinkedHashSet<UUID>();
        for (var item : value) {
            if (!item.isTextual()) throw new BadRequestException("conditions." + field + " must contain valid ids");
            try { ids.add(UUID.fromString(item.asText())); }
            catch (IllegalArgumentException invalid) { throw new BadRequestException("conditions." + field + " must contain valid ids"); }
        }
        if (ids.isEmpty()) return List.of();
        Integer count = jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE organisation_id=:org AND id IN (:ids)",
                new MapSqlParameterSource("org", organisationId).addValue("ids", ids), Integer.class);
        if (count == null || count != ids.size())
            throw new BadRequestException("conditions." + field + " contains " + (table.equals("places") ? "places" : "zones") + " that are not in this account");
        return ids.stream().map(UUID::toString).toList();
    }

    private static AlertRuleConditions.Schedule schedule(JsonNode node) {
        if (node == null || node.isNull()) return null;
        if (!node.isObject()) throw new BadRequestException("conditions.schedule must be an object or null");
        for (var names = node.fieldNames(); names.hasNext(); ) {
            String key = names.next();
            if (!SCHEDULE_KEYS.contains(key)) throw new BadRequestException("conditions.schedule." + key + " is not supported");
        }
        var daysNode = node.get("days");
        if (daysNode == null || !daysNode.isArray() || daysNode.isEmpty()) throw new BadRequestException("conditions.schedule.days must list at least one day (1=Mon..7=Sun)");
        var days = new TreeSet<Integer>();
        for (var day : daysNode) {
            if (!day.isInt() || day.asInt() < 1 || day.asInt() > 7) throw new BadRequestException("conditions.schedule.days must contain numbers 1 (Mon) to 7 (Sun)");
            days.add(day.asInt());
        }
        return new AlertRuleConditions.Schedule(List.copyOf(days), time(node, "start"), time(node, "end"));
    }

    private static String time(JsonNode node, String field) {
        var value = node.get(field);
        if (value == null || !value.isTextual() || !value.asText().matches("([01]\\d|2[0-3]):[0-5]\\d"))
            throw new BadRequestException("conditions.schedule." + field + " must be a time in HH:mm format");
        try { return LocalTime.parse(value.asText()).toString(); }
        catch (DateTimeParseException invalid) { throw new BadRequestException("conditions.schedule." + field + " must be a time in HH:mm format"); }
    }

    private List<AlertRuleDto> toDtos(List<AlertRuleEntity> found) {
        var names = new HashMap<UUID, String>();
        accounts.findAllById(found.stream().map(AlertRuleEntity::getOrganisationId).distinct().toList())
                .forEach(account -> names.put(account.getId(), account.getName()));
        return found.stream().map(rule -> new AlertRuleDto(rule.getId(), rule.getOrganisationId(), names.get(rule.getOrganisationId()),
                rule.getName(), rule.getType(), rule.isEnabled(), rule.getConditions(),
                rule.getVehicleIds().stream().map(UUID::fromString).toList(), rule.isNotifyWeb(), rule.isNotifyEmail(),
                List.copyOf(rule.getEmails()), rule.getCooldownMinutes(), rule.getCreatedAt(), rule.getUpdatedAt())).toList();
    }

    /** Seeds the catalogue defaults for an account that has no rules yet (idempotent). */
    @Transactional
    public void seedDefaults(OrganisationEntity account) {
        if (account == null || account.getId() == null || rules.existsByOrganisationId(account.getId())) return;
        var created = new ArrayList<AlertRuleEntity>();
        for (var info : AlertRuleCatalogue.all()) {
            var rule = new AlertRuleEntity();
            rule.setOrganisationId(account.getId());
            rule.setName(info.label());
            rule.setType(info.type().name());
            rule.setEnabled(info.enabledByDefault());
            var conditions = info.defaults();
            if (info.type() == AlertType.OVERSPEED && account.getDefaultSpeedLimitKmh() != null)
                conditions = new AlertRuleConditions(Math.max(5d, Math.min(300d, account.getDefaultSpeedLimitKmh())), null, null, null, null, null, null);
            if (info.type() == AlertType.IDLE_EXCEEDED && account.getIdleThresholdMinutes() != null)
                conditions = new AlertRuleConditions(null, Math.max(1, Math.min(1440, account.getIdleThresholdMinutes())), null, null, null, null, null);
            rule.setConditions(conditions);
            created.add(rule);
        }
        rules.saveAll(created);
        rules.flush();
        changed(account.getId());
    }
}
