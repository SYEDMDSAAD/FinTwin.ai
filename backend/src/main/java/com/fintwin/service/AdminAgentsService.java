package com.fintwin.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * What each AI agent has been doing, for Admin → AI Agents: counts and
 * hit rates only, never anyone's data. The shared demo account is left out
 * of every figure (its data is generated), as in the other admin stats.
 */
@Service
public class AdminAgentsService {

    private static final Logger log = LoggerFactory.getLogger(AdminAgentsService.class);

    /** Below this hit rate, on at least MIN_REVIEWS answers, an agent is flagged. */
    static final double FLAG_BELOW = 0.90;
    static final int MIN_REVIEWS = 10;

    /** Joined to every per-user table so the demo account never counts. */
    private static final String REAL = " JOIN users u ON u.id = x.user_id AND COALESCE(u.role, 'USER') <> 'DEMO' ";

    private final JdbcTemplate db;

    @Autowired(required = false)
    @Qualifier("aiRestTemplate")
    private RestTemplate ai;

    @org.springframework.beans.factory.annotation.Value("${ai.service.url:http://localhost:8000}")
    private String aiUrl;

    public AdminAgentsService(JdbcTemplate db) {
        this.db = db;
    }

    /**
     * One agent's card.
     * status: "working" (did something in the last 7 days), "quiet" (nothing
     * lately), "check" (its answers are being corrected too often), "off".
     */
    public record Agent(String key, String name, String does, String status, String statusNote,
                        List<Figure> figures, String lastActive) {}

    public record Figure(String label, String value) {}

    public List<Agent> agents() {
        LocalDateTime now = LocalDateTime.now();
        Timestamp week = Timestamp.valueOf(now.minusDays(7)), month = Timestamp.valueOf(now.minusDays(30));
        List<Agent> out = new ArrayList<>();
        out.add(safe("sorting", () -> sorting(week)));
        out.add(safe("classifier", this::classifier));
        out.add(safe("watch", () -> watch(week, month)));
        out.add(safe("weekly", () -> weekly()));
        out.add(safe("contributions", () -> contributions(week)));
        out.add(safe("copilot", () -> copilot(month)));
        out.add(safe("documents", () -> documents(month)));
        out.add(nudges());
        return out;
    }

    private Agent safe(String key, java.util.function.Supplier<Agent> f) {
        try {
            return f.get();
        } catch (RuntimeException e) {
            log.warn("Admin agent stats failed for {}: {}", key, e.getClass().getSimpleName());
            return new Agent(key, key, "", "check", "Figures couldn't be read", List.of(), null);
        }
    }

    // ── each agent ───────────────────────────────────────────────────────────

    Agent sorting(Timestamp week) {
        Map<String, Object> r = db.queryForMap(
                "SELECT COUNT(*) AS sorted," +
                " COUNT(*) FILTER (WHERE x.category_review = 'CONFIRMED') AS confirmed," +
                " COUNT(*) FILTER (WHERE x.category_review = 'CORRECTED') AS corrected," +
                " COUNT(*) FILTER (WHERE x.category_review IS NULL) AS waiting," +
                " COUNT(DISTINCT x.user_id) AS users" +
                " FROM transaction x" + REAL + "WHERE x.category_source = 'LLM_AUTO'");
        Timestamp last = db.queryForObject("SELECT MAX(x.created_at) FROM agent_alert x" + REAL + "WHERE x.agent = 'SORT'", Timestamp.class);
        long confirmed = n(r, "confirmed"), corrected = n(r, "corrected");
        Double hit = rate(confirmed, confirmed + corrected);
        String status = flagged(hit, confirmed + corrected) ? "check" : active(last, week) ? "working" : "quiet";
        return new Agent("sorting", "Sorting agent",
                "Sorts new payments after each import when the model is sure; the user confirms or corrects in one tap.",
                status, hitNote(hit, confirmed + corrected, "kept as sorted"),
                List.of(fig("Payments sorted", n(r, "sorted")), fig("Users helped", n(r, "users")),
                        fig("Kept as sorted", confirmed), fig("Corrected", corrected), fig("Not reviewed yet", n(r, "waiting")),
                        new Figure("Right when reviewed", pct(hit))),
                iso(last));
    }

    Agent classifier() {
        Map<?, ?> info = null;
        if (ai != null) {
            try {
                info = ai.getForObject(aiUrl + "/categories/classifier", Map.class);
            } catch (RuntimeException e) {
                log.debug("Classifier status unavailable: {}", e.getClass().getSimpleName());
            }
        }
        if (info == null) {
            return new Agent("classifier", "FinTwin's category model",
                    "Answers payees it's confident about before Gemini is asked.",
                    "check", "The AI service didn't answer", List.of(), null);
        }
        if (!Boolean.TRUE.equals(info.get("loaded"))) {
            return new Agent("classifier", "FinTwin's category model",
                    "Answers payees it's confident about before Gemini is asked.",
                    "off", "Not trained yet: every payee goes to Gemini (docs/ml/category-classifier.md)", List.of(), null);
        }
        Object threshold = info.get("threshold");
        List<Figure> f = new ArrayList<>();
        f.add(new Figure("Trained", String.valueOf(info.get("trained"))));
        f.add(new Figure("Labelled rows", String.valueOf(info.get("rows"))));
        f.add(new Figure("Users in training", String.valueOf(info.get("users"))));
        f.add(new Figure("Right on new users", pct(num(info.get("accuracy")))));
        f.add(new Figure("Acts alone from", threshold == null ? "never yet" : pct(num(threshold)) + " confidence"));
        f.add(new Figure("Right when it acts", pct(num(info.get("surePrecision")))));
        f.add(new Figure("Payees it answers", pct(num(info.get("sureShare")))));
        return new Agent("classifier", "FinTwin's category model",
                "Answers payees it's confident about before Gemini is asked.",
                threshold == null ? "quiet" : "working",
                threshold == null ? "Loaded, but not yet sure enough to act alone" : "Answering locally", f, null);
    }

    Agent watch(Timestamp week, Timestamp month) {
        Map<String, Object> r = db.queryForMap(
                "SELECT COUNT(*) FILTER (WHERE x.created_at > ?) AS week, COUNT(*) FILTER (WHERE x.created_at > ?) AS month," +
                " COUNT(DISTINCT x.user_id) FILTER (WHERE x.created_at > ?) AS users, MAX(x.created_at) AS last" +
                " FROM agent_alert x" + REAL + "WHERE x.agent = 'WATCH'", week, month, month);
        Map<String, Object> fb = db.queryForMap(
                "SELECT COUNT(*) FILTER (WHERE x.verdict = 'CONFIRMED') AS yes, COUNT(*) FILTER (WHERE x.verdict = 'NOT_ANOMALY') AS no" +
                " FROM anomaly_feedback x" + REAL);
        long yes = n(fb, "yes"), no = n(fb, "no");
        Double hit = rate(yes, yes + no);
        Timestamp last = (Timestamp) r.get("last");
        String status = flagged(hit, yes + no) ? "check" : active(last, week) ? "working" : "quiet";
        return new Agent("watch", "Watch agent",
                "Checks each import for unusual spending and rings the bell when something stands out.",
                status, hitNote(hit, yes + no, "confirmed unusual"),
                List.of(fig("Alerts, last 7 days", n(r, "week")), fig("Alerts, last 30 days", n(r, "month")),
                        fig("Users alerted (30 days)", n(r, "users")), fig("Users said: really unusual", yes),
                        fig("Users said: normal", no), new Figure("Right when answered", pct(hit))),
                iso(last));
    }

    Agent weekly() {
        LocalDate fourWeeks = LocalDate.now().minusWeeks(4);
        Map<String, Object> r = db.queryForMap(
                "SELECT COUNT(*) AS written, COUNT(*) FILTER (WHERE x.viewed_at IS NOT NULL) AS read," +
                " COUNT(DISTINCT x.user_id) AS users, MAX(x.created_at) AS last" +
                " FROM weekly_report x" + REAL + "WHERE x.week_start >= ?", java.sql.Date.valueOf(fourWeeks));
        long written = n(r, "written"), read = n(r, "read");
        Timestamp last = (Timestamp) r.get("last");
        return new Agent("weekly", "Weekly agent",
                "Writes each user's weekly report the first time they open FinTwin that week.",
                active(last, Timestamp.valueOf(LocalDateTime.now().minusDays(7))) ? "working" : "quiet",
                written == 0 ? "No reports in the last 4 weeks" : pct(rate(read, written)) + " of reports were opened",
                List.of(fig("Reports, last 4 weeks", written), fig("Opened", read), fig("Users", n(r, "users"))),
                iso(last));
    }

    Agent contributions(Timestamp week) {
        Map<String, Object> plans = db.queryForMap(
                "SELECT COUNT(*) AS plans, COUNT(DISTINCT x.user_id) AS users FROM goal_contribution_plan x" + REAL + "WHERE x.active");
        Map<String, Object> r = db.queryForMap(
                "SELECT COUNT(*) FILTER (WHERE x.status = 'MATCHED') AS matched," +
                " COUNT(*) FILTER (WHERE x.status = 'CONFIRMED') AS confirmed," +
                " COUNT(*) FILTER (WHERE x.status = 'SKIPPED') AS skipped, MAX(x.created_at) AS last" +
                " FROM goal_contribution x" + REAL);
        long matched = n(r, "matched"), confirmed = n(r, "confirmed");
        Timestamp last = (Timestamp) r.get("last");
        return new Agent("contributions", "Contributions agent",
                "Finds each month's goal contribution in the bank data; asks the user when it can't.",
                active(last, week) ? "working" : "quiet",
                matched + confirmed == 0 ? "No instalments yet" : pct(rate(matched, matched + confirmed)) + " found without asking",
                List.of(fig("Monthly plans", n(plans, "plans")), fig("Users with plans", n(plans, "users")),
                        fig("Found in bank data", matched), fig("User said paid", confirmed), fig("Skipped", n(r, "skipped"))),
                iso(last));
    }

    Agent copilot(Timestamp month) {
        Map<String, Object> r = db.queryForMap(
                "SELECT COUNT(*) FILTER (WHERE x.rating = 1) AS up, COUNT(*) FILTER (WHERE x.rating = -1) AS down," +
                " MAX(x.created_at) AS last FROM copilot_feedback x" + REAL + "WHERE x.created_at > ?", month);
        Long calls = db.queryForObject("SELECT COALESCE(SUM(x.calls), 0) FROM ai_token_usage x" + REAL +
                "WHERE x.feature IN ('copilot', 'advisor') AND x.usage_date > ?", Long.class, java.sql.Date.valueOf(LocalDate.now().minusDays(30)));
        long up = n(r, "up"), down = n(r, "down");
        Double hit = rate(up, up + down);
        String status = flagged(hit, up + down) ? "check" : calls != null && calls > 0 ? "working" : "quiet";
        return new Agent("copilot", "Copilot",
                "Answers questions about the user's own money with its tools (spending, goals, portfolio, anomalies).",
                status, hitNote(hit, up + down, "rated helpful"),
                List.of(fig("Questions, last 30 days", calls == null ? 0 : calls), fig("Rated helpful", up), fig("Rated not helpful", down),
                        new Figure("Helpful when rated", pct(hit))),
                iso((Timestamp) r.get("last")));
    }

    Agent documents(Timestamp month) {
        Long calls = db.queryForObject("SELECT COALESCE(SUM(x.calls), 0) FROM ai_token_usage x" + REAL +
                "WHERE x.feature = 'document_extract' AND x.usage_date > ?", Long.class, java.sql.Date.valueOf(LocalDate.now().minusDays(30)));
        long c = calls == null ? 0 : calls;
        return new Agent("documents", "Import agent (Fill from PDF)",
                "Reads an insurance policy or loan PDF and fills the form for the user to check.",
                c > 0 ? "working" : "quiet", c == 0 ? "Not used in the last 30 days" : "Used " + c + " times in 30 days",
                List.of(fig("PDFs read, last 30 days", c)), null);
    }

    Agent nudges() {
        return new Agent("nudges", "Bell agents",
                "Budget, subscription, goal, SIP, tax, wishlist, step-up and contribution nudges, worked out fresh each time the bell opens.",
                "working", "Computed live, so there's nothing stored to count",
                List.of(new Figure("Agents", "8")), null);
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    static long n(Map<String, Object> r, String k) {
        Object v = r.get(k);
        return v instanceof Number x ? x.longValue() : 0L;
    }

    static Figure fig(String label, long v) {
        return new Figure(label, String.format(Locale.ENGLISH, "%,d", v));
    }

    static Double rate(long part, long whole) {
        return whole <= 0 ? null : (double) part / whole;
    }

    static boolean flagged(Double hit, long reviewed) {
        return hit != null && reviewed >= MIN_REVIEWS && hit < FLAG_BELOW;
    }

    static String pct(Double v) {
        return v == null ? "—" : Math.round(v * 100) + "%";
    }

    static Double num(Object o) {
        return o instanceof Number x ? x.doubleValue() : null;
    }

    static String hitNote(Double hit, long reviewed, String what) {
        if (hit == null) return "No answers from users yet";
        String s = pct(hit) + " " + what + " (" + reviewed + " answers)";
        return flagged(hit, reviewed) ? s + ": below " + pct(FLAG_BELOW) + ", worth a look" : s;
    }

    static boolean active(Timestamp last, Timestamp since) {
        return last != null && last.after(since);
    }

    static String iso(Timestamp t) {
        return t == null ? null : t.toLocalDateTime().withNano(0).toString();
    }
}
