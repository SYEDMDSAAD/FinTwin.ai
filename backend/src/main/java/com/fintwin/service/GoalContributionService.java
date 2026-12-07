package com.fintwin.service;

import com.fintwin.audit.Audited;
import com.fintwin.exception.BadRequestException;
import com.fintwin.exception.ConflictException;
import com.fintwin.exception.NotFoundException;
import com.fintwin.model.*;
import com.fintwin.repository.*;
import com.fintwin.security.SecurityUtils;
import com.fintwin.util.ContributionMath;
import com.fintwin.util.ContributionMath.Due;
import com.fintwin.util.ContributionMath.Plan;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.*;

/**
 * Recurring goal contributions, and the contributions agent that matches each
 * month's instalment to the bank debit that paid it. The agent runs after
 * every import and when goals are opened; it only records what it found
 * (MATCHED). Anything it can't find is asked about once, and the user answers
 * with one tap: paid another way (CONFIRMED) or skipped this month (SKIPPED).
 */
@Service
public class GoalContributionService {

    private static final Logger log = LoggerFactory.getLogger(GoalContributionService.class);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final double MAX_AMOUNT = 1_00_00_000;

    private final GoalContributionPlanRepository plans;
    private final GoalContributionRepository rows;
    private final FinancialGoalRepository goals;
    private final SipPlanRepository sips;
    private final TransactionRepository transactions;
    private final UserRepository users;
    private final TransactionTemplate writes;

    public GoalContributionService(GoalContributionPlanRepository plans, GoalContributionRepository rows,
                                   FinancialGoalRepository goals, SipPlanRepository sips,
                                   TransactionRepository transactions, UserRepository users,
                                   PlatformTransactionManager txManager) {
        this.plans = plans;
        this.rows = rows;
        this.goals = goals;
        this.sips = sips;
        this.transactions = transactions;
        this.users = users;
        this.writes = new TransactionTemplate(txManager);
        this.writes.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public record PlanView(String key, double amount, int day, String payeeHint, boolean fromSip, String sipFund) {}
    public record MonthView(String month, String dueDate, double amount, String status) {}
    public record GoalView(long goalId, PlanView plan, List<MonthView> months) {}

    static LocalDate today() { return LocalDate.now(IST); }

    // ── Reading ─────────────────────────────────────────────────────────────

    /** Every source of monthly instalments: plans, and SIPs linked to a goal. */
    List<Plan> plansFor(User user) {
        List<Plan> out = new ArrayList<>();
        for (GoalContributionPlan p : plans.findByUserAndActiveTrue(user)) {
            if (p.getAmount() == null || p.getGoal() == null) continue;
            out.add(new Plan("plan:" + p.getId(), p.getGoal().getId(), p.getGoal().getTitle(),
                    p.getAmount().doubleValue(), p.getDayOfMonth(), p.getStartsOn(), p.getPayeeHint(), true));
        }
        for (SipPlan s : sips.findByUserOrderByCreatedAtAsc(user)) {
            FinancialGoal g = s.getGoal();
            if (g == null || s.getAmount() == null || s.getNextDebitDate() == null || !"Monthly".equals(s.getFrequency())) continue;
            if (Boolean.TRUE.equals(g.getCompleted())) continue;
            LocalDate starts = g.getCreatedAt() != null ? g.getCreatedAt().withDayOfMonth(1) : today().withDayOfMonth(1);
            if (s.getNextDebitDate().isAfter(starts)) starts = s.getNextDebitDate();   // first instalment still to come
            out.add(new Plan("sip:" + s.getId(), g.getId(), g.getTitle(), s.getAmount().doubleValue(),
                    s.getNextDebitDate().getDayOfMonth(), starts, null, false));
        }
        out.removeIf(p -> goalCompleted(p.goalId()));
        return out;
    }

    private boolean goalCompleted(long goalId) {
        return goals.findById(goalId).map(g -> Boolean.TRUE.equals(g.getCompleted())).orElse(true);
    }

    /** How the stored instalments count toward goal progress. */
    public ContributionMath.Counted counted(User user) {
        if (user == null || user.getId() == null) return ContributionMath.Counted.NONE;
        List<ContributionMath.Row> list = new ArrayList<>();
        for (GoalContribution c : rows.findByUser(user)) {
            if (c.getAmount() == null || c.getGoal() == null) continue;
            YearMonth m;
            try { m = YearMonth.parse(c.getMonth()); } catch (RuntimeException e) { continue; }
            list.add(new ContributionMath.Row(c.getGoal().getId(), m, c.getAmount().doubleValue(),
                    c.getStatus(), Boolean.TRUE.equals(c.getCountedInSavings())));
        }
        return ContributionMath.count(list);
    }

    /** Instalments the user should be asked about (for the bell). */
    public List<Due> toAsk(User user) {
        LocalDate today = today();
        return ContributionMath.toAsk(ContributionMath.dueWithoutRecord(plansFor(user), recordedKeys(user), today), today);
    }

    private Set<String> recordedKeys(User user) {
        Set<String> out = new HashSet<>();
        for (GoalContribution c : rows.findByUser(user)) out.add(c.getSourceKey() + "|" + c.getMonth());
        return out;
    }

    @PreAuthorize("hasAuthority('READ_OWN_GOALS')")
    public List<GoalView> overview() {
        User user = currentUser();
        runAgent(user);
        LocalDate today = today();
        List<Plan> all = plansFor(user);
        Map<String, GoalContribution> stored = new HashMap<>();
        for (GoalContribution c : rows.findByUser(user)) stored.put(c.getSourceKey() + "|" + c.getMonth(), c);
        Set<String> ask = new HashSet<>();
        for (Due d : ContributionMath.toAsk(ContributionMath.dueWithoutRecord(all, stored.keySet(), today), today)) {
            ask.add(ContributionMath.recordKey(d.plan().key(), d.month()));
        }
        Map<Long, SipPlan> sipById = new HashMap<>();
        for (SipPlan s : sips.findByUserOrderByCreatedAtAsc(user)) sipById.put(s.getId(), s);

        List<GoalView> out = new ArrayList<>();
        for (Plan p : all) {
            List<MonthView> months = new ArrayList<>();
            YearMonth current = YearMonth.from(today);
            for (int back = ContributionMath.LOOKBACK_MONTHS - 1; back >= 0; back--) {
                YearMonth m = current.minusMonths(back);
                LocalDate due = ContributionMath.dueDate(p.day(), m);
                if (due.isBefore(p.startsOn())) continue;
                GoalContribution c = stored.get(ContributionMath.recordKey(p.key(), m));
                String status = c != null ? c.getStatus()
                        : due.isAfter(today) ? "UPCOMING"
                        : ask.contains(ContributionMath.recordKey(p.key(), m)) ? "ASK" : "WAITING";
                double amount = c != null && c.getAmount() != null ? c.getAmount().doubleValue() : p.amount();
                months.add(new MonthView(m.toString(), due.toString(), amount, status));
            }
            boolean sip = p.key().startsWith("sip:");
            SipPlan s = sip ? sipById.get(Long.parseLong(p.key().substring(4))) : null;
            out.add(new GoalView(p.goalId(), new PlanView(p.key(), p.amount(), p.day(), p.hint(), sip,
                    s != null ? s.getFundName() : null), months));
        }
        return out;
    }

    // ── The contributions agent ─────────────────────────────────────────────

    /**
     * Matches due instalments to bank debits and records them. Never throws:
     * an agent must not fail the import or page that runs it. Returns how
     * many instalments it matched.
     */
    public int runAgent(User user) {
        if (user == null || user.getId() == null) return 0;
        try {
            LocalDate today = today();
            List<GoalContribution> stored = rows.findByUser(user);
            Set<String> recorded = new HashSet<>();
            Set<Long> used = new HashSet<>();
            for (GoalContribution c : stored) {
                recorded.add(c.getSourceKey() + "|" + c.getMonth());
                if (c.getTransactionId() != null) used.add(c.getTransactionId());
            }
            List<Due> due = ContributionMath.dueWithoutRecord(plansFor(user), recorded, today);
            if (due.isEmpty()) return 0;
            LocalDate from = due.get(0).date().minusDays(ContributionMath.EARLY_DAYS);
            List<Transaction> recent = transactions.findSince(user.getId(), from);
            int saved = 0;
            for (ContributionMath.Match m : ContributionMath.match(due, recent, used)) {
                if (record(user, m.due(), GoalContribution.MATCHED, m.amount(), m.transactionId(), m.countedInSavings())) saved++;
            }
            if (saved > 0) log.info("Contributions agent matched {} instalment(s) for user {}", saved, user.getId());
            return saved;
        } catch (RuntimeException e) {
            log.warn("Contributions agent skipped for user {}: {}", user.getId(), e.getClass().getSimpleName());
            return 0;
        }
    }

    /** Saves one instalment row in its own transaction; false when another request already did. */
    private boolean record(User user, Due due, String status, double amount, Long transactionId, boolean countedInSavings) {
        try {
            return Boolean.TRUE.equals(writes.execute(s -> {
                FinancialGoal goal = goals.findById(due.plan().goalId()).orElse(null);
                if (goal == null) return false;
                GoalContribution c = new GoalContribution();
                c.setUser(user);
                c.setGoal(goal);
                c.setSourceKey(due.plan().key());
                c.setMonth(due.month().toString());
                c.setAmount(BigDecimal.valueOf(Math.round(amount * 100) / 100.0));
                c.setStatus(status);
                c.setTransactionId(transactionId);
                c.setCountedInSavings(countedInSavings);
                rows.save(c);
                return true;
            }));
        } catch (DataIntegrityViolationException e) {
            return false;   // a parallel request recorded the same month first
        }
    }

    // ── Writes from the user ────────────────────────────────────────────────

    @PreAuthorize("hasAuthority('WRITE_OWN_GOALS')")
    @Audited(action = "WRITE", resource = "goals", description = "Recurring goal contribution set")
    public GoalView setPlan(Long goalId, double amount, int day, String payeeHint) {
        if (!Double.isFinite(amount) || amount < 1 || amount > MAX_AMOUNT) {
            throw new BadRequestException("Enter a monthly amount up to ₹1,00,00,000");
        }
        if (day < 1 || day > 31) throw new BadRequestException("Pick a day of the month from 1 to 31");
        String hint = payeeHint == null ? null : payeeHint.trim();
        if (hint != null && hint.isEmpty()) hint = null;
        if (hint != null && hint.length() > 60) throw new BadRequestException("Keep the bank wording under 60 characters");
        User user = currentUser();
        FinancialGoal goal = ownGoal(goalId, user);
        final String h = hint;
        writes.executeWithoutResult(s -> {
            GoalContributionPlan p = plans.findByGoalAndActiveTrue(goal).orElseGet(() -> {
                GoalContributionPlan n = new GoalContributionPlan();
                n.setUser(user);
                n.setGoal(goal);
                // From the start of this month, so an instalment that already went out this month counts
                n.setStartsOn(today().withDayOfMonth(1));
                return n;
            });
            p.setAmount(BigDecimal.valueOf(Math.round(amount * 100) / 100.0));
            p.setDayOfMonth(day);
            p.setPayeeHint(h);
            plans.save(p);
        });
        return viewFor(goalId);
    }

    @PreAuthorize("hasAuthority('WRITE_OWN_GOALS')")
    @Audited(action = "WRITE", resource = "goals", description = "Recurring goal contribution stopped")
    public void stopPlan(Long goalId) {
        User user = currentUser();
        FinancialGoal goal = ownGoal(goalId, user);
        writes.executeWithoutResult(s -> plans.findByGoalAndActiveTrue(goal).ifPresent(p -> {
            p.setActive(false);
            plans.save(p);
        }));
    }

    /**
     * The user's answer for one month: "paid" (went out some way the bank data
     * doesn't show), "skip", or "undo" (forget the answer; the agent looks again).
     * A month the agent matched to a debit can only be undone.
     */
    @PreAuthorize("hasAuthority('WRITE_OWN_GOALS')")
    @Audited(action = "WRITE", resource = "goals", description = "Goal contribution month answered")
    public GoalView answer(Long goalId, String month, String answer) {
        User user = currentUser();
        ownGoal(goalId, user);
        YearMonth m;
        try { m = YearMonth.parse(month); } catch (RuntimeException e) { throw new BadRequestException("month must look like 2026-11"); }
        LocalDate today = today();
        Plan plan = plansFor(user).stream().filter(p -> p.goalId() == goalId && p.askWhenMissing()).findFirst()
                .orElseThrow(() -> new NotFoundException("This goal has no monthly contribution"));
        LocalDate due = ContributionMath.dueDate(plan.day(), m);
        if (due.isAfter(today) || due.isBefore(plan.startsOn())) throw new BadRequestException("That month's contribution isn't due");
        Optional<GoalContribution> existing = rows.findByUserAndSourceKeyAndMonth(user, plan.key(), m.toString());
        switch (answer == null ? "" : answer) {
            case "undo" -> existing.ifPresent(c -> writes.executeWithoutResult(s -> rows.deleteById(c.getId())));
            case "paid", "skip" -> {
                if (existing.isPresent()) throw new ConflictException("That month is already recorded. Undo it first.");
                record(user, new Due(plan, m, due), "paid".equals(answer) ? GoalContribution.CONFIRMED : GoalContribution.SKIPPED,
                        plan.amount(), null, false);
            }
            default -> throw new BadRequestException("answer must be paid, skip or undo");
        }
        return viewFor(goalId);
    }

    private GoalView viewFor(Long goalId) {
        return overview().stream().filter(v -> v.goalId() == goalId).findFirst().orElse(new GoalView(goalId, null, List.of()));
    }

    private User currentUser() {
        return users.findByEmail(SecurityUtils.getCurrentUserEmail()).orElseThrow(() -> new NotFoundException("User not found"));
    }

    private FinancialGoal ownGoal(Long goalId, User user) {
        FinancialGoal goal = goals.findById(goalId).orElseThrow(() -> new NotFoundException("Goal not found"));
        if (goal.getUser() == null || !Objects.equals(goal.getUser().getId(), user.getId())) throw new NotFoundException("Goal not found");
        if (Boolean.TRUE.equals(goal.getCompleted())) throw new ConflictException("This goal is already complete.");
        return goal;
    }
}
