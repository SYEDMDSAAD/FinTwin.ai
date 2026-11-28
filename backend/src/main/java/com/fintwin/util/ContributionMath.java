package com.fintwin.util;

import com.fintwin.model.Transaction;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/**
 * Recurring goal contributions: which instalments are due, which bank debit
 * paid each one, and how they count toward goal progress. Pure functions; the
 * contributions agent ({@link com.fintwin.service.GoalContributionService})
 * does the reading and writing.
 */
public final class ContributionMath {

    private ContributionMath() {}

    /** A debit may be this far off the plan amount (bank charges, rounding). */
    public static final double TOLERANCE = 0.02;
    /** Without a payee hint, the amount must match to the rupee. */
    public static final double EXACT = 1.0;
    /** Days before and after the plan day a debit may land. */
    public static final int EARLY_DAYS = 3, LATE_DAYS = 5;
    /** How far back the agent looks for instalments without a record. */
    public static final int LOOKBACK_MONTHS = 3;
    /** Days after the plan day before the user is asked whether it went out. */
    public static final int ASK_AFTER_DAYS = 3;
    /** The user is only asked about instalments this recent. */
    public static final int ASK_WITHIN_DAYS = 40;

    /**
     * A source of monthly instalments: a contribution plan ("plan:7") or a SIP
     * linked to the goal ("sip:3"). {@code askWhenMissing} is false for SIPs,
     * whose missed instalments the SIP nudge already reports.
     */
    public record Plan(String key, long goalId, String goalTitle, double amount, int day,
                       LocalDate startsOn, String hint, boolean askWhenMissing) {}

    /** One instalment that fell due and has no record yet. */
    public record Due(Plan plan, YearMonth month, LocalDate date) {}

    /** A due instalment paired with the debit that paid it. */
    public record Match(Due due, long transactionId, double amount, boolean countedInSavings) {}

    /** A stored instalment, as goal progress needs it. */
    public record Row(long goalId, YearMonth month, double amount, String status, boolean countedInSavings) {}

    /**
     * How stored instalments count:
     *  - earmarks: per month, money that goes to the goal first from that month's savings;
     *  - addBack:  per month, matched debits that lowered measured savings (an
     *              investment is saving, not spending), added back to the pool;
     *  - onTop:    per goal, instalments the user confirmed paying some way the
     *              bank data doesn't show, counted on top like "Add money".
     */
    public record Counted(Map<YearMonth, Map<Long, Double>> earmarks,
                          Map<YearMonth, Double> addBack,
                          Map<Long, Double> onTop) {
        public static final Counted NONE = new Counted(Map.of(), Map.of(), Map.of());
    }

    public static String recordKey(String sourceKey, YearMonth month) {
        return sourceKey + "|" + month;
    }

    /** The plan day in that month; the month's last day when it is shorter. */
    public static LocalDate dueDate(int day, YearMonth month) {
        return month.atDay(Math.max(1, Math.min(day, month.lengthOfMonth())));
    }

    /** Instalments due on or before today, within the lookback, with no record yet. Oldest first. */
    public static List<Due> dueWithoutRecord(List<Plan> plans, Set<String> recorded, LocalDate today) {
        List<Due> out = new ArrayList<>();
        YearMonth current = YearMonth.from(today);
        for (Plan p : plans) {
            if (p.amount() <= 0 || p.startsOn() == null) continue;
            for (int back = LOOKBACK_MONTHS - 1; back >= 0; back--) {
                YearMonth m = current.minusMonths(back);
                LocalDate date = dueDate(p.day(), m);
                if (date.isAfter(today) || date.isBefore(p.startsOn())) continue;
                if (recorded.contains(recordKey(p.key(), m))) continue;
                out.add(new Due(p, m, date));
            }
        }
        out.sort(Comparator.comparing(Due::date));
        return out;
    }

    /**
     * Pairs each due instalment with the debit that most likely paid it. A
     * debit pays at most one instalment, and debits in {@code usedTransactionIds}
     * (already matched earlier) are never reused.
     *
     * With a payee hint, the debit must name it and come within 2% of the
     * amount. Without one, the amount must match to the rupee and the debit
     * must look like saving (a transfer to one's own account or an investment),
     * so a same-sized bill is never taken for a contribution.
     */
    public static List<Match> match(List<Due> due, List<Transaction> transactions, Set<Long> usedTransactionIds) {
        Set<Long> used = new HashSet<>(usedTransactionIds);
        List<Match> out = new ArrayList<>();
        for (Due d : due) {
            Transaction best = null;
            long bestGap = Long.MAX_VALUE;
            for (Transaction t : transactions) {
                if (!pays(d, t) || used.contains(t.getId())) continue;
                long gap = Math.abs(t.getDate().toEpochDay() - d.date().toEpochDay());
                if (gap < bestGap) { best = t; bestGap = gap; }
            }
            if (best == null) continue;
            used.add(best.getId());
            out.add(new Match(d, best.getId(), -best.getAmount(), !TransactionMath.isSelfTransfer(best)));
        }
        return out;
    }

    static boolean pays(Due d, Transaction t) {
        if (t.getId() == null || t.getAmount() == null || t.getAmount() >= 0 || t.getDate() == null) return false;
        if (t.getDate().isBefore(d.date().minusDays(EARLY_DAYS)) || t.getDate().isAfter(d.date().plusDays(LATE_DAYS))) return false;
        double paid = -t.getAmount(), want = d.plan().amount();
        String hint = d.plan().hint() == null ? "" : d.plan().hint().trim().toLowerCase(Locale.ROOT);
        if (!hint.isEmpty()) {
            String m = t.getMerchant() == null ? "" : t.getMerchant().toLowerCase(Locale.ROOT);
            return m.contains(hint) && Math.abs(paid - want) <= want * TOLERANCE;
        }
        boolean saving = TransactionMath.isSelfTransfer(t) || "Investments".equalsIgnoreCase(t.getCategory());
        return saving && Math.abs(paid - want) <= EXACT;
    }

    /** Due instalments the user should be asked about: past the grace days, recent, and from a plan that asks. */
    public static List<Due> toAsk(List<Due> unmatched, LocalDate today) {
        return unmatched.stream()
                .filter(d -> d.plan().askWhenMissing())
                .filter(d -> !today.isBefore(d.date().plusDays(ASK_AFTER_DAYS)))
                .filter(d -> !d.date().isBefore(today.minusDays(ASK_WITHIN_DAYS)))
                .toList();
    }

    public static Counted count(List<Row> rows) {
        Map<YearMonth, Map<Long, Double>> earmarks = new HashMap<>();
        Map<YearMonth, Double> addBack = new HashMap<>();
        Map<Long, Double> onTop = new HashMap<>();
        for (Row r : rows) {
            if (r.amount() <= 0 || r.month() == null) continue;
            switch (r.status()) {
                case "MATCHED" -> {
                    earmarks.computeIfAbsent(r.month(), m -> new HashMap<>()).merge(r.goalId(), r.amount(), Double::sum);
                    if (r.countedInSavings()) addBack.merge(r.month(), r.amount(), Double::sum);
                }
                case "CONFIRMED" -> onTop.merge(r.goalId(), r.amount(), Double::sum);
                default -> { }   // SKIPPED counts nothing
            }
        }
        return new Counted(earmarks, addBack, onTop);
    }

    /** Two earmark maps added together (Spend Guard plans and contributions). */
    public static Map<YearMonth, Map<Long, Double>> merge(Map<YearMonth, Map<Long, Double>> a,
                                                         Map<YearMonth, Map<Long, Double>> b) {
        Map<YearMonth, Map<Long, Double>> out = new HashMap<>();
        for (var src : List.of(a, b)) {
            src.forEach((m, goals) -> goals.forEach((g, v) ->
                    out.computeIfAbsent(m, x -> new HashMap<>()).merge(g, v, Double::sum)));
        }
        return out;
    }
}
