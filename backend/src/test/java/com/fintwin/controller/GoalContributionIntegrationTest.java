package com.fintwin.controller;

import com.fintwin.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Recurring goal contributions: the agent finds the debit, or the user answers. */
@SuppressWarnings({"rawtypes", "unchecked"})
class GoalContributionIntegrationTest extends AbstractIntegrationTest {

    static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    private <T> ResponseEntity<T> call(String token, HttpMethod method, String path, Object body, Class<T> type) {
        HttpHeaders h = authHeaders(token);
        h.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.exchange(baseUrl() + path, method, new HttpEntity<>(body, h), type);
    }

    private Number goal(String token, String title) {
        return (Number) call(token, HttpMethod.POST, "/api/v1/goals",
                Map.of("title", title, "targetAmount", 100000, "durationMonths", 10), Map.class).getBody().get("id");
    }

    private Map thisMonth(Map view) {
        List<Map> months = (List<Map>) view.get("months");
        return months.stream().filter(m -> YearMonth.from(TODAY).toString().equals(m.get("month"))).findFirst().orElseThrow();
    }

    @Test
    void theAgentMatchesTheMonthsDebitAfterAnImport() {
        String token = seedUserAndGetToken("contrib-match@example.com", "Test@1234");
        Number id = goal(token, "Goa trip");
        Number other = goal(token, "Laptop");   // same monthly target, no contribution
        ResponseEntity<Map> set = call(token, HttpMethod.PUT, "/api/v1/goals/" + id + "/contribution",
                Map.of("amount", 5000, "day", TODAY.getDayOfMonth(), "payeeHint", "RD ACCOUNT"), Map.class);
        assertThat(set.getStatusCode()).isEqualTo(HttpStatus.OK);

        call(token, HttpMethod.POST, "/api/v1/transactions/batch?accountType=BANK", List.of(
                Map.of("date", TODAY.toString(), "merchant", "SALARY ACME LTD", "amount", 50000),
                Map.of("date", TODAY.toString(), "merchant", "GROWW SIP RD ACCOUNT 7781", "amount", -5000)), Map.class);

        List<Map> views = call(token, HttpMethod.GET, "/api/v1/goals/contributions", null, List.class).getBody();
        Map view = views.stream().filter(v -> id.longValue() == ((Number) v.get("goalId")).longValue()).findFirst().orElseThrow();
        assertThat(thisMonth(view)).containsEntry("status", "MATCHED");

        List<Map> goals = call(token, HttpMethod.GET, "/api/v1/goals", null, List.class).getBody();
        // Without the contribution the month's savings would split evenly; the
        // matched instalment goes to its goal first, so the Goa trip is ahead.
        double goa = progress(goals, id), laptop = progress(goals, other);
        assertThat(goa).isGreaterThan(laptop);
        assertThat(goa + laptop).isEqualTo(50.0);   // 50,000 saved, the invested 5,000 counts as saved
    }

    private static double progress(List<Map> goals, Number id) {
        return goals.stream().filter(x -> id.longValue() == ((Number) x.get("id")).longValue())
                .map(x -> ((Number) x.get("progressPercent")).doubleValue()).findFirst().orElseThrow();
    }

    @Test
    void paidAnotherWayCountsAndCanBeUndone() {
        String token = seedUserAndGetToken("contrib-paid@example.com", "Test@1234");
        Number id = goal(token, "Bike");
        call(token, HttpMethod.PUT, "/api/v1/goals/" + id + "/contribution",
                Map.of("amount", 5000, "day", TODAY.getDayOfMonth()), Map.class);
        String month = YearMonth.from(TODAY).toString();

        Map paid = call(token, HttpMethod.POST, "/api/v1/goals/" + id + "/contribution/" + month,
                Map.of("answer", "paid"), Map.class).getBody();
        assertThat(thisMonth(paid)).containsEntry("status", "CONFIRMED");
        List<Map> goals = call(token, HttpMethod.GET, "/api/v1/goals", null, List.class).getBody();
        assertThat(((Number) goals.get(0).get("progressPercent")).doubleValue()).isEqualTo(5.0);

        // answering twice is refused; undo forgets it
        assertThat(call(token, HttpMethod.POST, "/api/v1/goals/" + id + "/contribution/" + month,
                Map.of("answer", "skip"), Map.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        Map undone = call(token, HttpMethod.POST, "/api/v1/goals/" + id + "/contribution/" + month,
                Map.of("answer", "undo"), Map.class).getBody();
        assertThat(thisMonth(undone).get("status")).isIn("ASK", "WAITING");
    }

    @Test
    void badInputAndOtherPeoplesGoalsAreRefused() {
        String owner = seedUserAndGetToken("contrib-owner@example.com", "Test@1234");
        Number id = goal(owner, "Laptop");
        assertThat(call(owner, HttpMethod.PUT, "/api/v1/goals/" + id + "/contribution",
                Map.of("amount", 0, "day", 5), Map.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(owner, HttpMethod.PUT, "/api/v1/goals/" + id + "/contribution",
                Map.of("amount", 500, "day", 40), Map.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        String other = seedUserAndGetToken("contrib-other@example.com", "Test@1234");
        assertThat(call(other, HttpMethod.PUT, "/api/v1/goals/" + id + "/contribution",
                Map.of("amount", 500, "day", 5), Map.class).getStatusCode().is4xxClientError()).isTrue();

        // stopping removes it from the overview
        call(owner, HttpMethod.PUT, "/api/v1/goals/" + id + "/contribution", Map.of("amount", 500, "day", 5), Map.class);
        assertThat(call(owner, HttpMethod.DELETE, "/api/v1/goals/" + id + "/contribution", null, Void.class)
                .getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(owner, HttpMethod.GET, "/api/v1/goals/contributions", null, List.class).getBody()).isEmpty();
    }
}
