package com.trackpro.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** To/Cc/Bcc schedules, legacy recipient compatibility and the account-scoped contact book, with the email provider off. */
@SpringBootTest @AutoConfigureMockMvc(print = MockMvcPrint.NONE) @ActiveProfiles("test")
class ReportRecipientsIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean AuthAbuseGuard abuse;
    @Autowired MockMvc http; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired RoleRepository roles;
    @Autowired OrganisationRepository organisations; @Autowired JwtService jwt; @Autowired PasswordEncoder encoder;
    @Autowired ReportScheduleRepository schedules; @Autowired ReportDeliveryRunRepository runs; @Autowired ReportScheduleService service;
    record Tenant(UUID account, String admin, String viewer, String adminEmail) {}
    Tenant tenant() {
        String id = UUID.randomUUID().toString(); var account = new OrganisationEntity();
        account.setName("Recipients " + id); account.setSlug("recipients-" + id); account.setAdminEmail(id + "@example.test"); account.setStatus("Active"); account.setVehicleLimit(50); account = organisations.saveAndFlush(account);
        var admin = user(account, "admin-" + id + "@example.test", "Ada Admin " + id, RoleName.TENANT_ADMIN);
        var viewer = user(account, "viewer-" + id + "@example.test", "Vic Viewer " + id, RoleName.VIEWER);
        return new Tenant(account.getId(), token(admin), token(viewer), admin.getEmail());
    }
    UserEntity user(OrganisationEntity account, String email, String name, RoleName role) {
        var user = new UserEntity(); user.setEmail(email); user.setDisplayName(name); user.setPasswordHash(encoder.encode("x")); user.setEnabled(true); user.setOrganisation(account); user.setRoles(new LinkedHashSet<>(List.of(roles.findByName(role).orElseThrow()))); return users.saveAndFlush(user);
    }
    String token(UserEntity user) { return "Bearer " + jwt.createAccessToken(new TrackProUserPrincipal(user.getId(), user.getEmail(), "", true, PlatformRoles.effective(user)), Instant.now()); }
    MockHttpServletResponse call(MockHttpServletRequestBuilder request, String auth, Object body) throws Exception {
        request.header("Authorization", auth); if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        return http.perform(request).andReturn().getResponse();
    }
    JsonNode json(MockHttpServletResponse response) throws Exception { return mapper.readTree(response.getContentAsString()); }
    Map<String, Object> schedule(String channel) {
        var nextRun = LocalDateTime.now(ZoneId.of("Africa/Nairobi")).plusDays(1).withSecond(0).withNano(0).toString();
        return new HashMap<>(Map.of("name", "Weekly service", "reportKind", "maintenance-history", "frequency", "WEEKLY", "timeZone", "Africa/Nairobi", "nextRunLocal", nextRun, "periodDays", 7, "format", "csv", "channel", channel, "active", true));
    }
    static List<String> strings(JsonNode node) { var result = new ArrayList<String>(); node.forEach(value -> result.add(value.asText())); return result; }

    @Test void savesToCcBccDeduplicatedWhileTheProviderIsOffAndRejectsInvalidLists() throws Exception {
        var a = tenant();
        var metadata = json(call(get("/api/v1/report-schedules/metadata"), a.admin(), null));
        assertFalse(metadata.path("emailConfigured").asBoolean()); assertEquals(50, metadata.path("maxRecipients").asInt()); assertTrue(metadata.path("contactsAvailable").asBoolean());
        var body = schedule("EMAIL"); body.put("to", List.of("Ops@Example.test", "lead@example.test")); body.put("cc", List.of("ops@example.test", "finance@example.test")); body.put("bcc", List.of("audit@example.test", "LEAD@example.test"));
        var saved = call(post("/api/v1/report-schedules"), a.admin(), body); assertEquals(200, saved.getStatus(), saved.getContentAsString());
        var row = json(saved);
        assertEquals(List.of("Ops@Example.test", "lead@example.test"), strings(row.path("to"))); assertEquals(List.of("finance@example.test"), strings(row.path("cc"))); assertEquals(List.of("audit@example.test"), strings(row.path("bcc")));
        assertEquals(strings(row.path("to")), strings(row.path("recipients")), "older clients still read To as recipients"); assertEquals(4, row.path("recipientCount").asInt());
        var entity = schedules.findById(UUID.fromString(row.path("id").asText())).orElseThrow(); assertEquals(entity.toJson, entity.recipientsJson, "the legacy column mirrors To for rollback");

        var noTo = schedule("EMAIL"); noTo.put("cc", List.of("cc@example.test"));
        var rejected = call(post("/api/v1/report-schedules"), a.admin(), noTo); assertEquals(400, rejected.getStatus()); assertTrue(rejected.getContentAsString().contains("To"));
        var invalid = schedule("EMAIL"); invalid.put("to", List.of("ok@example.test")); invalid.put("bcc", List.of("not-an-address"));
        rejected = call(post("/api/v1/report-schedules"), a.admin(), invalid); assertEquals(400, rejected.getStatus()); assertTrue(rejected.getContentAsString().contains("not-an-address"));
        var tooMany = schedule("EMAIL"); tooMany.put("to", java.util.stream.IntStream.range(0, 51).mapToObj(i -> "p" + i + "@example.test").toList());
        assertEquals(400, call(post("/api/v1/report-schedules"), a.admin(), tooMany).getStatus());
        var inApp = schedule("IN_APP"); inApp.put("to", List.of("ignored@example.test"));
        var inAppRow = json(call(post("/api/v1/report-schedules"), a.admin(), inApp)); assertEquals(0, inAppRow.path("recipientCount").asInt());
        assertEquals(403, call(post("/api/v1/report-schedules"), a.viewer(), body).getStatus());
    }

    @Test void legacyRecipientsAreReadAsToEverywhere() throws Exception {
        var a = tenant();
        var body = schedule("EMAIL"); body.put("recipients", List.of("legacy@example.test", "Legacy@example.test"));
        var row = json(call(post("/api/v1/report-schedules"), a.admin(), body));
        assertEquals(List.of("legacy@example.test"), strings(row.path("to")), "the pre-Cc/Bcc request field is accepted as To");
        // A row written by an application version from before V70 only has the legacy column.
        var entity = schedules.findById(UUID.fromString(row.path("id").asText())).orElseThrow();
        entity.toJson = "[]"; entity.recipientsJson = "[\"old@example.test\"]"; schedules.saveAndFlush(entity);
        var listed = json(call(get("/api/v1/report-schedules"), a.admin(), null)).path("content");
        JsonNode found = null; for (var item : listed) if (item.path("id").asText().equals(entity.id.toString())) found = item;
        assertNotNull(found); assertEquals(List.of("old@example.test"), strings(found.path("to")));
        // A run queued before V70 carries only "recipients" in its configuration snapshot.
        var legacy = mapper.readValue("{\"area\":\"reports\",\"name\":\"n\",\"reportKind\":\"maintenance-history\",\"timeZone\":\"UTC\",\"periodDays\":7,\"format\":\"csv\",\"channel\":\"EMAIL\",\"recipients\":[\"x@example.test\"],\"organisationIds\":null}", ReportScheduleService.Configuration.class);
        assertEquals(List.of("x@example.test"), legacy.addressees().to()); assertTrue(legacy.addressees().cc().isEmpty()); assertTrue(legacy.addressees().bcc().isEmpty());
        // Queuing snapshots To/Cc/Bcc.
        var run = json(call(post("/api/v1/report-schedules/" + entity.id + "/run").header("Idempotency-Key", "k-" + UUID.randomUUID()), a.admin(), null));
        var stored = runs.findById(UUID.fromString(run.path("id").asText())).orElseThrow();
        var configuration = mapper.readValue(stored.configurationJson, ReportScheduleService.Configuration.class);
        assertEquals(List.of("old@example.test"), configuration.addressees().to());
    }

    @Test void providerEventsUpdateRecipientResults() throws Exception {
        var a = tenant(); var body = schedule("EMAIL"); body.put("to", List.of("one@example.test", "two@example.test"));
        var row = json(call(post("/api/v1/report-schedules"), a.admin(), body));
        var run = new ReportDeliveryRun(); run.scheduleId = UUID.fromString(row.path("id").asText()); run.createdBy = users.findByEmailIgnoreCase(a.adminEmail()).orElseThrow().getId(); run.organisationId = a.account(); run.plannedAt = Instant.now(); run.status = "COMPLETED"; run.configurationJson = "{}"; run.providerMessageId = "msg-" + UUID.randomUUID();
        run.deliveryJson = mapper.writeValueAsString(List.of(new ReportScheduleService.Delivery("one@example.test", "TO", "SENT", run.providerMessageId, null, Instant.now()), new ReportScheduleService.Delivery("two@example.test", "TO", "SENT", run.providerMessageId, null, Instant.now())));
        run = runs.saveAndFlush(run);
        assertTrue(service.providerEvent(run.providerMessageId, "delivered", List.of("ONE@example.test")));
        assertTrue(service.providerEvent(run.providerMessageId, "bounced", List.of("two@example.test")));
        assertFalse(service.providerEvent("unknown", "bounced", List.of()));
        var history = json(call(get("/api/v1/report-schedules/" + run.scheduleId + "/runs"), a.admin(), null)).path("content").get(0);
        assertEquals("PARTIAL", history.path("status").asText());
        assertEquals("DELIVERED", history.path("deliveries").get(0).path("status").asText()); assertEquals("BOUNCED", history.path("deliveries").get(1).path("status").asText());
    }

    @Test void contactsAreScopedToTheAccountAndReadOnlyForViewers() throws Exception {
        var a = tenant(); var b = tenant();
        var contact = Map.of("name", "Fiona Finance", "email", "Fiona@Partner.test", "company", "Partner Ltd", "jobTitle", "Controller", "phone", "+254 700 000000");
        var created = call(post("/api/v1/report-schedules/contacts"), a.admin(), contact); assertEquals(201, created.getStatus(), created.getContentAsString());
        String id = json(created).path("id").asText(); assertEquals(a.account().toString(), json(created).path("organisationId").asText());
        assertEquals(400, call(post("/api/v1/report-schedules/contacts"), a.admin(), Map.of("name", "Dup", "email", "fiona@partner.test")).getStatus(), "one contact per address and account");
        assertEquals(201, call(post("/api/v1/report-schedules/contacts"), b.admin(), contact).getStatus(), "another account may hold the same address");
        assertEquals(400, call(post("/api/v1/report-schedules/contacts"), a.admin(), Map.of("name", "Bad", "email", "nope")).getStatus());

        // Tenant B can neither see nor change tenant A's contact.
        var bList = json(call(get("/api/v1/report-schedules/contacts"), b.admin(), null)).path("content");
        assertEquals(1, bList.size()); assertEquals(b.account().toString(), bList.get(0).path("organisationId").asText());
        assertEquals(404, call(get("/api/v1/report-schedules/contacts/" + id), b.admin(), null).getStatus());
        assertEquals(404, call(put("/api/v1/report-schedules/contacts/" + id), b.admin(), contact).getStatus());
        assertEquals(404, call(delete("/api/v1/report-schedules/contacts/" + id), b.admin(), null).getStatus());
        assertEquals(403, call(get("/api/v1/report-schedules/contacts?organisationId=" + a.account()), b.admin(), null).getStatus());
        assertEquals(403, call(post("/api/v1/report-schedules/contacts"), b.admin(), Map.of("name", "X", "email", "x@example.test", "organisationId", a.account().toString())).getStatus());

        // Viewers read but cannot write.
        assertEquals(1, json(call(get("/api/v1/report-schedules/contacts?search=partner"), a.viewer(), null)).path("content").size());
        assertEquals(403, call(post("/api/v1/report-schedules/contacts"), a.viewer(), Map.of("name", "V", "email", "v@example.test")).getStatus());
        assertEquals(403, call(put("/api/v1/report-schedules/contacts/" + id), a.viewer(), contact).getStatus());
        assertEquals(403, call(delete("/api/v1/report-schedules/contacts/" + id), a.viewer(), null).getStatus());
        assertEquals(403, call(post("/api/v1/report-schedules/contacts/import"), a.viewer(), Map.of("rows", List.of(Map.of("email", "v@example.test")))).getStatus());

        // Recipient search offers the account's users and contacts, never another tenant's.
        var suggestions = json(call(get("/api/v1/report-schedules/recipients?search=a"), a.admin(), null));
        var emails = new ArrayList<String>(); suggestions.forEach(item -> emails.add(item.path("email").asText().toLowerCase()));
        assertTrue(emails.contains(a.adminEmail())); assertTrue(emails.contains("fiona@partner.test")); assertFalse(emails.contains(b.adminEmail()));
        assertEquals(403, call(get("/api/v1/report-schedules/recipients?organisationId=" + a.account()), b.admin(), null).getStatus());
        var resolved = json(call(get("/api/v1/report-schedules/recipients?email=FIONA@partner.test&email=" + b.adminEmail() + "&email=" + a.adminEmail()), a.admin(), null));
        assertEquals(2, resolved.size(), resolved.toString()); assertEquals("USER", resolved.get(0).path("type").asText()); assertEquals("Fiona Finance", resolved.get(1).path("name").asText());

        // Edit, import (create + update + per-row failures) and delete.
        var edited = call(put("/api/v1/report-schedules/contacts/" + id), a.admin(), Map.of("name", "Fiona F.", "email", "fiona@partner.test", "version", json(created).path("version").asLong())); assertEquals(200, edited.getStatus(), edited.getContentAsString());
        assertNull(json(edited).path("company").textValue());
        var imported = json(call(post("/api/v1/report-schedules/contacts/import"), a.admin(), Map.of("rows", List.of(Map.of("name", "New", "email", "new@partner.test"), Map.of("name", "Fiona Again", "email", "FIONA@partner.test"), Map.of("name", "Broken", "email", "broken"), Map.of("name", "Twice", "email", "new@partner.test")))));
        assertEquals(1, imported.path("created").asInt()); assertEquals(1, imported.path("updated").asInt()); assertEquals(2, imported.path("failed").size()); assertEquals(4, imported.path("failed").get(0).path("row").asInt());
        assertEquals(204, call(delete("/api/v1/report-schedules/contacts/" + id), a.admin(), null).getStatus());
        assertEquals(404, call(get("/api/v1/report-schedules/contacts/" + id), a.admin(), null).getStatus());
        // The maintenance workspace shares the same address book.
        assertEquals(1, json(call(get("/api/v1/maintenance/report-schedules/contacts"), a.admin(), null)).path("content").size());
    }
}
