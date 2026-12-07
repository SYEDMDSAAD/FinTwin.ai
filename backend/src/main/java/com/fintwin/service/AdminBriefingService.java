package com.fintwin.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * The admin briefing agent: today's state of FinTwin in a few lines, and
 * what needs the admin's attention. The facts and the attention list are
 * worked out here from counts; the AI service only words the summary, from
 * those same figures (no user's data goes into it). Without the AI, the
 * facts are shown as they are.
 */
@Service
public class AdminBriefingService {

    private static final Logger log = LoggerFactory.getLogger(AdminBriefingService.class);
    private static final String REAL = " COALESCE(role, 'USER') <> 'DEMO' ";
    static final Duration CACHE = Duration.ofMinutes(30);
    /** A ticket open longer than this is flagged. */
    static final int TICKET_DAYS = 2;

    private final JdbcTemplate db;
    private final AdminAgentsService agents;

    @Autowired(required = false)
    @Qualifier("aiRestTemplate")
    private RestTemplate ai;

    @Value("${ai.service.url:http://localhost:8000}")
    private String aiUrl;

    private volatile Briefing cached;
    private volatile Instant cachedAt = Instant.EPOCH;

    public AdminBriefingService(JdbcTemplate db, AdminAgentsService agents) {
        this.db = db;
        this.agents = agents;
    }

    /** tone: "bad" (act today), "warn" (look soon), "info". link: the admin tab to open. */
    public record Attention(String tone, String text, String link) {}

    public record Briefing(String summary, boolean summaryByAi, List<String> facts,
                           List<Attention> attention, Map<String, Long> numbers, String at) {}

    public Briefing briefing(boolean refresh) {
        Briefing b = cached;
        if (!refresh && b != null && cachedAt.plus(CACHE).isAfter(Instant.now())) return b;
        b = build();
        cached = b;
        cachedAt = Instant.now();
        return b;
    }

    Briefing build() {
        LocalDateTime now = LocalDateTime.now();
        Map<String, Long> n = new LinkedHashMap<>();
        Map<String, Object> users = db.queryForMap("SELECT COUNT(*) AS total," +
                " COUNT(*) FILTER (WHERE created_at > ?) AS new_day," +
                " COUNT(*) FILTER (WHERE created_at > ?) AS new_week," +
                " COUNT(*) FILTER (WHERE last_login_at > ?) AS active_week," +
                " COUNT(*) FILTER (WHERE onboarding_completed) AS onboarded" +
                " FROM users WHERE" + REAL,
                ts(now.minusDays(1)), ts(now.minusDays(7)), ts(now.minusDays(7)));
        users.forEach((k, v) -> n.put("users_" + k, v instanceof Number x ? x.longValue() : 0L));
        n.put("users_with_data", one("SELECT COUNT(DISTINCT t.user_id) FROM transaction t JOIN users u ON u.id = t.user_id WHERE" + REAL.replace("role", "u.role")));
        n.put("tickets_open", one("SELECT COUNT(*) FROM support_tickets WHERE COALESCE(status, 'OPEN') <> 'RESOLVED'"));
        n.put("tickets_stale", one("SELECT COUNT(*) FROM support_tickets WHERE COALESCE(status, 'OPEN') <> 'RESOLVED' AND created_at < ?",
                ts(now.minusDays(TICKET_DAYS))));
        n.put("visitors_week", one("SELECT COUNT(DISTINCT visitor_id) FROM site_visits WHERE visit_date > ?",
                java.sql.Date.valueOf(LocalDate.now().minusDays(7))));
        n.put("demo_week", one("SELECT COUNT(*) FROM demo_sessions WHERE started_at > ?", ts(now.minusDays(7))));
        n.put("ai_calls_today", one("SELECT COALESCE(SUM(a.calls), 0) FROM ai_token_usage a JOIN users u ON u.id = a.user_id" +
                " WHERE a.usage_date = ? AND" + REAL.replace("role", "u.role"), java.sql.Date.valueOf(LocalDate.now())));
        n.put("blocked_ips", one("SELECT COUNT(*) FROM blocked_ips WHERE expires_at IS NULL OR expires_at > ?", ts(now)));

        List<AdminAgentsService.Agent> agentList = agents.agents();

        List<String> facts = new ArrayList<>();
        facts.add(n.get("users_total") + " users; " + n.get("users_new_day") + " joined in the last day, " + n.get("users_new_week") + " this week");
        facts.add(n.get("users_active_week") + " signed in this week; " + n.get("users_with_data") + " have added data");
        facts.add(n.get("visitors_week") + " visitors and " + n.get("demo_week") + " demo sessions in the last 7 days");
        facts.add(n.get("ai_calls_today") + " AI calls today");
        facts.add(n.get("tickets_open") + " support tickets open");
        for (AdminAgentsService.Agent a : agentList) {
            if (a.statusNote() != null && !a.statusNote().isBlank()) facts.add(a.name() + ": " + a.statusNote());
        }

        List<Attention> attention = attention(n, agentList);
        String summary = null;
        boolean byAi = false;
        if (ai != null) {
            try {
                Map<?, ?> r = ai.postForObject(aiUrl + "/admin/briefing", Map.of("facts", facts,
                        "attention", attention.stream().map(Attention::text).toList()), Map.class);
                Object s = r == null ? null : r.get("summary");
                if (s instanceof String str && !str.isBlank()) { summary = str.trim(); byAi = true; }
            } catch (RuntimeException e) {
                log.debug("Briefing summary unavailable: {}", e.getClass().getSimpleName());
            }
        }
        if (summary == null) summary = String.join(". ", facts.subList(0, Math.min(3, facts.size()))) + ".";
        return new Briefing(summary, byAi, facts, attention, n, now.withNano(0).toString());
    }

    /** What the admin should look at, most urgent first. Pure, so it's tested directly. */
    static List<Attention> attention(Map<String, Long> n, List<AdminAgentsService.Agent> agentList) {
        List<Attention> out = new ArrayList<>();
        long stale = n.getOrDefault("tickets_stale", 0L), open = n.getOrDefault("tickets_open", 0L);
        if (stale > 0) out.add(new Attention("bad", stale + (stale == 1 ? " support ticket has" : " support tickets have")
                + " waited more than " + TICKET_DAYS + " days", "tickets"));
        else if (open > 0) out.add(new Attention("warn", open + (open == 1 ? " support ticket is" : " support tickets are") + " open", "tickets"));
        for (AdminAgentsService.Agent a : agentList) {
            if ("check".equals(a.status())) out.add(new Attention("warn", a.name() + ": " + a.statusNote(), "agents"));
        }
        long newWeek = n.getOrDefault("users_new_week", 0L), withData = n.getOrDefault("users_with_data", 0L),
                total = n.getOrDefault("users_total", 0L);
        if (total >= 5 && withData * 2 < total) {
            out.add(new Attention("info", "Fewer than half the users (" + withData + " of " + total
                    + ") have added any data: the import step is where people stop", "growth"));
        }
        if (newWeek == 0 && n.getOrDefault("visitors_week", 0L) > 20) {
            out.add(new Attention("info", n.get("visitors_week") + " visitors this week but no sign-ups", "growth"));
        }
        long blocked = n.getOrDefault("blocked_ips", 0L);
        if (blocked > 0) out.add(new Attention("info", blocked + (blocked == 1 ? " IP address is" : " IP addresses are") + " blocked", "security"));
        return out;
    }

    private long one(String sql, Object... args) {
        try {
            Long v = db.queryForObject(sql, Long.class, args);
            return v == null ? 0 : v;
        } catch (RuntimeException e) {
            log.debug("Briefing figure skipped: {}", e.getClass().getSimpleName());
            return 0;
        }
    }

    private static Timestamp ts(LocalDateTime t) {
        return Timestamp.valueOf(t);
    }
}
