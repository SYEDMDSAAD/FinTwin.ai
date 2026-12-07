package com.fintwin.util;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Where each credit card stands this cycle, and what the card agent says
 * about it. Pure, so it's tested directly.
 *
 * Interest is shown as maths, not advice: Indian cards typically charge
 * about 3.5% a month on whatever is left after the due date, and new
 * purchases lose their interest-free days until the bill is cleared.
 */
public final class CardMath {

    private CardMath() {}

    /** Typical monthly finance charge on an Indian credit card. */
    public static final double MONTHLY_RATE = 0.035;
    /** Remind this many days before the due date (and again on the last day). */
    public static final int REMIND_DAYS = 5;
    /** Above this share of the limit, credit scores tend to suffer. */
    public static final double HIGH_USE = 0.30;
    /** A payment within this of the bill counts as the full amount. */
    static final double ROUNDING = 1.0;

    public enum Status { NO_BILL, DUE, PAID, PART_PAID, OVERDUE }

    /** One card as the agent sees it. paid: what reached the card since the statement. */
    public record Card(long id, String name, String last4, Double limit, Double bill, Double minimum,
                       LocalDate dueDate, LocalDate statementDate, double paid) {}

    public record View(Card card, Status status, Long daysLeft, double left, Double utilisation, Double interestPerMonth) {}

    public static View view(Card c, LocalDate today) {
        if (c.bill() == null || c.bill() <= 0 || c.dueDate() == null) {
            return new View(c, Status.NO_BILL, null, 0, null, null);
        }
        double left = Math.max(0, c.bill() - c.paid());
        long days = ChronoUnit.DAYS.between(today, c.dueDate());
        Status s;
        if (left <= ROUNDING) s = Status.PAID;
        else if (days < 0 && c.paid() + ROUNDING < minimumOf(c)) s = Status.OVERDUE;
        else if (days < 0) s = Status.PART_PAID;
        else s = Status.DUE;
        if (s == Status.PAID) left = 0;
        Double use = c.limit() != null && c.limit() > 0 ? round(left / c.limit() * 1000) / 1000.0 : null;
        // What the unpaid part would cost a month once the due date passes
        Double interest = s == Status.PAID ? null : (double) Math.round(left * MONTHLY_RATE);
        return new View(c, s, days, round(left), use, interest);
    }

    /** A bill falling due further ahead than this belongs to the next salary. */
    public static final int CYCLE_DAYS = 35;

    /**
     * What's still owed on bills that fall due before the next salary, or have
     * already passed their due date unpaid: the money a salary split must set
     * aside first.
     */
    public static double dueThisCycle(List<Card> cards, LocalDate today) {
        double sum = 0;
        for (Card c : cards) {
            View v = view(c, today);
            if (v.status() == Status.PAID || v.status() == Status.NO_BILL) continue;
            if (v.daysLeft() > CYCLE_DAYS) continue;
            sum += v.left();
        }
        return sum;
    }

    /** The minimum the bank asked for, or its usual 5% when the message didn't say. */
    static double minimumOf(Card c) {
        return c.minimum() != null ? c.minimum() : Math.max(100, Math.round(c.bill() * 0.05));
    }

    /** The bell lines for one user's cards: due soon, overdue, part paid, then high use. */
    public static List<Notice> nudges(List<Card> cards, LocalDate today) {
        List<Notice> out = new ArrayList<>();
        for (Card c : cards) {
            View v = view(c, today);
            String who = label(c);
            switch (v.status()) {
                case DUE -> {
                    if (v.daysLeft() > REMIND_DAYS) break;
                    String when = v.daysLeft() == 0 ? "today" : v.daysLeft() == 1 ? "tomorrow" : "in " + v.daysLeft() + " days";
                    double min = minimumOf(c);
                    String rest = c.paid() > 0
                            ? " You've paid " + rupees(c.paid()) + " so far."
                            : " Paying only the " + rupees(min) + " minimum would leave " + rupees(v.left() - min)
                              + " costing about " + rupees((v.left() - min) * MONTHLY_RATE) + " a month in interest.";
                    // A late fee is days away: a warning, so the bell keeps it over everyday tips
                    out.add(new Notice("warning",
                            who + ": " + rupees(v.left()) + " due " + when + " (" + day(c.dueDate()) + ")." + rest));
                }
                case OVERDUE -> out.add(new Notice("danger", who + ": the " + day(c.dueDate()) + " bill wasn't paid. Pay at least the "
                        + rupees(Math.max(0, minimumOf(c) - c.paid())) + " minimum today to stop a late fee; the rest costs about "
                        + rupees(v.interestPerMonth()) + " a month in interest."));
                case PART_PAID -> {
                    // Only while it's fresh: a week after the due date the reminder has done its job
                    if (v.daysLeft() < -7) break;
                    out.add(new Notice("warning", who + ": " + rupees(v.left()) + " of the bill is still unpaid, costing about "
                            + rupees(v.interestPerMonth()) + " a month in interest, and new purchases lose their interest-free days until it's cleared."));
                }
                default -> { }
            }
            if (v.utilisation() != null && v.utilisation() >= HIGH_USE && v.status() != Status.OVERDUE) {
                out.add(new Notice("info", who + " is using " + Math.round(v.utilisation() * 100) + "% of its "
                        + rupees(c.limit()) + " limit. Above about 30% can lower your credit score."));
            }
        }
        return out;
    }

    public record Notice(String type, String message) {}

    static String label(Card c) {
        String name = c.name() == null || c.name().isBlank() ? "Credit card" : c.name();
        return c.last4() == null ? name : name + " ending " + c.last4();
    }

    static String day(LocalDate d) {
        return d.getDayOfMonth() + " " + d.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH);
    }

    static String rupees(double v) {
        return "₹" + String.format(java.util.Locale.ENGLISH, "%,d", Math.round(v));
    }

    private static double round(double v) {
        return Math.round(v);
    }
}
