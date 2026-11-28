package com.fintwin.controller;

import com.fintwin.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Admin → AI Agents and the briefing: every agent reports, and only admins see it. */
@SuppressWarnings({"rawtypes", "unchecked"})
class AdminAgentsIntegrationTest extends AbstractIntegrationTest {

    private <T> ResponseEntity<T> get(String token, String path, Class<T> type) {
        return restTemplate.exchange(baseUrl() + path, HttpMethod.GET, new HttpEntity<>(authHeaders(token)), type);
    }

    @Test
    void everyAgentHasACardWithAStatus() {
        // something for the contributions agent to count
        String user = seedUserAndGetToken("agents-user@example.com", "Test@1234");
        HttpHeaders h = authHeaders(user);
        h.setContentType(MediaType.APPLICATION_JSON);
        Number goal = (Number) restTemplate.exchange(baseUrl() + "/api/v1/goals", HttpMethod.POST,
                new HttpEntity<>(Map.of("title", "Trip", "targetAmount", 60000, "durationMonths", 6), h), Map.class).getBody().get("id");
        restTemplate.exchange(baseUrl() + "/api/v1/goals/" + goal + "/contribution", HttpMethod.PUT,
                new HttpEntity<>(Map.of("amount", 2000, "day", LocalDate.now(ZoneId.of("Asia/Kolkata")).getDayOfMonth()), h), Map.class);

        String admin = seedAdminAndGetToken("agents-admin@example.com", "Test@1234");
        ResponseEntity<List> r = get(admin, "/api/v1/admin/agents", List.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map> cards = r.getBody();
        assertThat(cards).extracting(c -> c.get("key"))
                .contains("sorting", "classifier", "watch", "weekly", "contributions", "copilot", "documents", "nudges");
        assertThat(cards).allSatisfy(c -> assertThat(c.get("status")).isIn("working", "quiet", "check", "off"));
        // every query ran: a failed one shows as this note
        assertThat(cards).noneSatisfy(c -> assertThat(c.get("statusNote")).isEqualTo("Figures couldn't be read"));
        Map contributions = cards.stream().filter(c -> "contributions".equals(c.get("key"))).findFirst().orElseThrow();
        List<Map> figures = (List<Map>) contributions.get("figures");
        assertThat(figures).anySatisfy(f -> {
            assertThat(f.get("label")).isEqualTo("Monthly plans");
            assertThat(Integer.parseInt(f.get("value").toString().replace(",", ""))).isGreaterThanOrEqualTo(1);
        });
    }

    @Test
    void theBriefingHasFactsAndASummaryEvenWithoutTheAiService() {
        String admin = seedAdminAndGetToken("briefing-admin@example.com", "Test@1234");
        Map b = get(admin, "/api/v1/admin/briefing?refresh=true", Map.class).getBody();
        assertThat((List) b.get("facts")).isNotEmpty();
        assertThat((String) b.get("summary")).isNotBlank();
        assertThat((Map) b.get("numbers")).containsKeys("users_total", "tickets_open", "users_with_data");
    }

    @Test
    void ordinaryUsersCantSeeEither() {
        String user = seedUserAndGetToken("agents-nosy@example.com", "Test@1234");
        assertThat(get(user, "/api/v1/admin/agents", String.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(get(user, "/api/v1/admin/briefing", String.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }
}
