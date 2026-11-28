package com.fintwin.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AdminBriefingAttentionTest {

    static AdminAgentsService.Agent agent(String status) {
        return new AdminAgentsService.Agent("watch", "Watch agent", "", status, "70% confirmed unusual (20 answers)", List.of(), null);
    }

    @Test
    void anOldTicketComesFirstAndAFlaggedAgentIsListed() {
        var out = AdminBriefingService.attention(Map.of("tickets_open", 3L, "tickets_stale", 1L), List.of(agent("check"), agent("working")));
        assertThat(out).extracting(AdminBriefingService.Attention::tone).containsExactly("bad", "warn");
        assertThat(out.get(0).text()).isEqualTo("1 support ticket has waited more than 2 days");
        assertThat(out.get(1).link()).isEqualTo("agents");
    }

    @Test
    void usersWithoutDataAndVisitorsWithoutSignupsAreNoticed() {
        var out = AdminBriefingService.attention(Map.of("users_total", 10L, "users_with_data", 3L,
                "users_new_week", 0L, "visitors_week", 45L), List.of());
        assertThat(out).extracting(AdminBriefingService.Attention::link).containsExactly("growth", "growth");
    }

    @Test
    void aQuietHealthyDayNeedsNothing() {
        assertThat(AdminBriefingService.attention(Map.of("users_total", 10L, "users_with_data", 8L, "users_new_week", 2L),
                List.of(agent("working")))).isEmpty();
    }
}
