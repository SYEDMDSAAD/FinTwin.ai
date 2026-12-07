package com.fintwin.controller;

import com.fintwin.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The card agent end to end: a bill SMS, the bell, a payment, and a card added by hand. */
@SuppressWarnings({"unchecked", "rawtypes"})
class CreditCardIntegrationTest extends AbstractIntegrationTest {

    static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    private <T> ResponseEntity<T> call(String token, HttpMethod method, String path, Object body, Class<T> type) {
        HttpHeaders h = authHeaders(token);
        h.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.exchange(path, method, new HttpEntity<>(body, h), type);
    }

    private void sms(String token, String body) {
        long now = System.currentTimeMillis();
        ResponseEntity<Map> r = call(token, HttpMethod.POST, "/api/v1/sms/import",
                Map.of("messages", List.of(Map.of("sender", "VM-HDFCBK", "body", body, "receivedAt", now, "timeGuessed", false))), Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void aBillSmsBecomesACardWithAReminderAndAPaymentClearsIt() {
        String token = seedUserAndGetToken("cards-sms@example.com", "Test@1234");
        String due = TODAY.plusDays(3).format(DateTimeFormatter.ofPattern("dd-MMM-yyyy", java.util.Locale.ENGLISH));
        String bill = "Your HDFC Bank Credit Card XX4821 statement is generated. Total Amt Due: Rs 18,400.00, Min Amt Due: Rs 920.00, Due Date: " + due;
        sms(token, bill);
        sms(token, bill);   // the same bill twice is one bill

        Map overview = call(token, HttpMethod.GET, "/api/v1/cards", null, Map.class).getBody();
        List<Map> cards = (List<Map>) overview.get("cards");
        assertThat(cards).hasSize(1);
        assertThat(cards.get(0).get("last4")).isEqualTo("4821");
        assertThat(cards.get(0).get("status")).isEqualTo("DUE");
        assertThat(((Number) cards.get(0).get("left")).doubleValue()).isEqualTo(18400.0);
        assertThat(((Number) overview.get("totalDue")).doubleValue()).isEqualTo(18400.0);
        // A bill isn't spending
        List<Map> txns = call(token, HttpMethod.GET, "/api/v1/transactions", null, List.class).getBody();
        assertThat(txns == null ? List.of() : txns).noneMatch(t -> String.valueOf(t.get("merchant")).contains("18,400"));

        List<Map> bell = call(token, HttpMethod.GET, "/api/v1/notifications", null, List.class).getBody();
        assertThat(bell).extracting(n -> (String) n.get("message"))
                .anyMatch(m -> m.startsWith("HDFC card ending 4821: ₹18,400 due in 3 days"));

        sms(token, "We have received payment of Rs 18,400.00 towards your HDFC Bank Credit Card XX4821. Thank you.");
        Map after = (Map) ((List) call(token, HttpMethod.GET, "/api/v1/cards", null, Map.class).getBody().get("cards")).get(0);
        assertThat(after.get("status")).isEqualTo("PAID");
        List<Map> bell2 = call(token, HttpMethod.GET, "/api/v1/notifications", null, List.class).getBody();
        assertThat(bell2).extracting(n -> (String) n.get("message")).noneMatch(m -> m.contains("ending 4821"));
        // Paying a card isn't income, so there's no savings rate to speak of
        assertThat(bell2).extracting(n -> (String) n.get("message")).noneMatch(m -> m.startsWith("Savings rate"));
    }

    @Test
    void aCardAddedByHandCanBeMarkedPaidAndDeleted() {
        String token = seedUserAndGetToken("cards-manual@example.com", "Test@1234");
        Map added = call(token, HttpMethod.POST, "/api/v1/cards", Map.of("name", "Axis Ace", "last4", "7702", "limit", 50000,
                "bill", 31200, "minimum", 1560, "dueDate", TODAY.plusDays(12).toString()), Map.class).getBody();
        Map card = (Map) ((List) added.get("cards")).get(0);
        assertThat(((Number) card.get("utilisation")).doubleValue()).isEqualTo(0.624);
        Number id = (Number) card.get("id");

        Map part = call(token, HttpMethod.POST, "/api/v1/cards/" + id + "/paid", Map.of("amount", 1200), Map.class).getBody();
        assertThat(((Number) ((Map) ((List) part.get("cards")).get(0)).get("left")).doubleValue()).isEqualTo(30000.0);
        Map full = call(token, HttpMethod.POST, "/api/v1/cards/" + id + "/paid", Map.of(), Map.class).getBody();
        assertThat(((Map) ((List) full.get("cards")).get(0)).get("status")).isEqualTo("PAID");

        assertThat(call(token, HttpMethod.POST, "/api/v1/cards", Map.of("name", "X", "last4", "123456789"), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(token, HttpMethod.DELETE, "/api/v1/cards/" + id, null, Void.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat((List) call(token, HttpMethod.GET, "/api/v1/cards", null, Map.class).getBody().get("cards")).isEmpty();
    }

    @Test
    void someoneElsesCardIsNotFound() {
        String a = seedUserAndGetToken("cards-a@example.com", "Test@1234");
        String b = seedUserAndGetToken("cards-b@example.com", "Test@1234");
        Map added = call(a, HttpMethod.POST, "/api/v1/cards", Map.of("name", "Mine", "bill", 1000, "dueDate", TODAY.plusDays(5).toString()), Map.class).getBody();
        Number id = (Number) ((Map) ((List) added.get("cards")).get(0)).get("id");
        assertThat(call(b, HttpMethod.POST, "/api/v1/cards/" + id + "/paid", Map.of(), Map.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(b, HttpMethod.DELETE, "/api/v1/cards/" + id, null, Void.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
