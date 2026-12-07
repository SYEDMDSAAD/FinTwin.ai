package com.fintwin.service;

import com.fintwin.exception.BadRequestException;
import com.fintwin.exception.NotFoundException;
import com.fintwin.model.CreditCard;
import com.fintwin.model.Transaction;
import com.fintwin.model.User;
import com.fintwin.repository.CreditCardRepository;
import com.fintwin.repository.TransactionRepository;
import com.fintwin.repository.UserRepository;
import com.fintwin.security.SecurityUtils;
import com.fintwin.util.CardBillParser;
import com.fintwin.util.CardMath;
import com.fintwin.util.TransactionMath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

/**
 * The card agent: keeps each credit card's bill and payments up to date from
 * the bank messages FinTwin already reads (SMS, alert emails), works out
 * where each card stands, and gives the bell its reminders. The user can add
 * or correct a card by hand; nothing here moves money.
 */
@Service
public class CreditCardService {

    private static final Logger log = LoggerFactory.getLogger(CreditCardService.class);
    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    static final int MAX_CARDS = 12;

    private final CreditCardRepository cards;
    private final TransactionRepository transactions;
    private final UserRepository users;

    public CreditCardService(CreditCardRepository cards, TransactionRepository transactions, UserRepository users) {
        this.cards = cards;
        this.transactions = transactions;
        this.users = users;
    }

    // ── From bank messages ───────────────────────────────────────────────────

    /**
     * Reads one bank message for a card bill or a card payment note.
     * @return true when it updated a card
     */
    @Transactional
    public boolean fromMessage(User user, String bank, String subject, String body, LocalDate received) {
        try {
            Optional<CardBillParser.Parsed> parsed = CardBillParser.parse(subject, body, received);
            if (parsed.isEmpty()) return false;
            if (parsed.get() instanceof CardBillParser.Bill b) return recordBill(user, bank, b);
            if (parsed.get() instanceof CardBillParser.Payment p) return recordPayment(user, p);
        } catch (RuntimeException e) {
            log.warn("Card message skipped for user #{}: {}", user.getId(), e.getClass().getSimpleName());
        }
        return false;
    }

    boolean recordBill(User user, String bank, CardBillParser.Bill b) {
        CreditCard c = find(user, bank, b.last4()).orElse(null);
        if (c == null) {
            if (cards.findByUserOrderByIdAsc(user).size() >= MAX_CARDS) return false;
            c = new CreditCard();
            c.setUser(user);
            c.setName(cardName(bank));
            c.setLast4(b.last4());
            c.setSource(CreditCard.ALERT);
        }
        boolean sameBill = b.dueDate().equals(c.getDueDate()) && c.getBillAmount() != null
                && Math.abs(c.getBillAmount().doubleValue() - b.total()) < 1;
        if (sameBill) return false;   // the SMS and the email for one bill
        // An older bill than the one on record isn't news
        if (c.getDueDate() != null && b.dueDate().isBefore(c.getDueDate())) return false;
        c.setBillAmount(BigDecimal.valueOf(b.total()));
        c.setMinimumDue(b.minimum() == null ? null : BigDecimal.valueOf(b.minimum()));
        c.setDueDate(b.dueDate());
        c.setStatementDate(b.statementDate());
        c.setPaidAmount(BigDecimal.ZERO);
        c.setUpdatedAt(LocalDateTime.now());
        cards.save(c);
        return true;
    }

    boolean recordPayment(User user, CardBillParser.Payment p) {
        List<CreditCard> mine = cards.findByUserOrderByIdAsc(user);
        CreditCard c = p.last4() != null
                ? mine.stream().filter(x -> p.last4().equals(x.getLast4())).findFirst().orElse(null)
                : (mine.size() == 1 ? mine.get(0) : null);
        if (c == null) return false;
        // The same note twice (SMS and email) is one payment
        if (p.date().equals(c.getLastPaidOn()) && c.getLastPaidAmount() != null
                && Math.abs(c.getLastPaidAmount().doubleValue() - p.amount()) < 1) return false;
        double paid = c.getPaidAmount() == null ? 0 : c.getPaidAmount().doubleValue();
        if (c.getStatementDate() == null || !p.date().isBefore(c.getStatementDate())) {
            c.setPaidAmount(BigDecimal.valueOf(paid + p.amount()));
        }
        c.setLastPaidOn(p.date());
        c.setLastPaidAmount(BigDecimal.valueOf(p.amount()));
        c.setUpdatedAt(LocalDateTime.now());
        cards.save(c);
        return true;
    }

    private Optional<CreditCard> find(User user, String bank, String last4) {
        List<CreditCard> mine = cards.findByUserOrderByIdAsc(user);
        if (last4 != null) {
            Optional<CreditCard> byDigits = mine.stream().filter(c -> last4.equals(c.getLast4())).findFirst();
            if (byDigits.isPresent()) return byDigits;
        }
        // No digits in the message: the one card from this bank, if there is exactly one
        String name = cardName(bank);
        List<CreditCard> sameBank = mine.stream().filter(c -> name.equalsIgnoreCase(c.getName())).toList();
        return last4 == null && sameBank.size() == 1 ? Optional.of(sameBank.get(0)) : Optional.empty();
    }

    static String cardName(String bank) {
        if (bank == null || bank.isBlank()) return "Credit card";
        String b = bank.trim();
        return (b.toLowerCase(Locale.ROOT).endsWith("card") ? b : b + " card");
    }

    // ── Where each card stands ───────────────────────────────────────────────

    /** Cards as the agent sees them, with bank-side bill payments counted. */
    public List<CardMath.Card> cardsFor(User user, LocalDate today) {
        List<CreditCard> mine = cards.findByUserOrderByIdAsc(user);
        if (mine.isEmpty()) return List.of();
        LocalDate from = mine.stream().map(CreditCard::getStatementDate).filter(Objects::nonNull)
                .min(Comparator.naturalOrder()).orElse(today.minusDays(45));
        Map<Long, Double> fromBank = bankPayments(mine, transactions.findSince(user.getId(), from));
        List<CardMath.Card> out = new ArrayList<>();
        for (CreditCard c : mine) {
            double alerts = c.getPaidAmount() == null ? 0 : c.getPaidAmount().doubleValue();
            // Both legs of one payment can be on record (the card's note and the bank debit): count it once
            double paid = Math.max(alerts, fromBank.getOrDefault(c.getId(), 0.0));
            out.add(new CardMath.Card(c.getId(), c.getName(), c.getLast4(), d(c.getCreditLimit()), d(c.getBillAmount()),
                    d(c.getMinimumDue()), c.getDueDate(), c.getStatementDate(), paid));
        }
        return out;
    }

    /**
     * Bank debits that paid a card bill since its statement. With one card
     * billed, they're its; with several, a debit goes to the card whose bill,
     * minimum or digits it matches, and is left out when that's unclear.
     */
    static Map<Long, Double> bankPayments(List<CreditCard> mine, List<Transaction> since) {
        List<CreditCard> billed = mine.stream().filter(c -> c.getBillAmount() != null && c.getStatementDate() != null).toList();
        Map<Long, Double> out = new HashMap<>();
        if (billed.isEmpty()) return out;
        for (Transaction t : since) {
            if (t.getAmount() == null || t.getAmount() >= 0 || t.getDate() == null) continue;
            boolean billPayment = TransactionMath.isCardBillPayment(t)
                    || (t.getMerchant() != null && TransactionMath.matchesCardPayment(t.getMerchant()));
            if (!billPayment || "CARD".equals(t.getSource())) continue;
            double amt = -t.getAmount();
            CreditCard to = null;
            if (billed.size() == 1) to = billed.get(0);
            else {
                List<CreditCard> match = billed.stream().filter(c ->
                        (c.getLast4() != null && t.getMerchant() != null && t.getMerchant().contains(c.getLast4()))
                        || Math.abs(c.getBillAmount().doubleValue() - amt) < 1
                        || (c.getMinimumDue() != null && Math.abs(c.getMinimumDue().doubleValue() - amt) < 1)).toList();
                if (match.size() == 1) to = match.get(0);
            }
            if (to != null && !t.getDate().isBefore(to.getStatementDate())) out.merge(to.getId(), amt, Double::sum);
        }
        return out;
    }

    /** Card bills Spend Guard's salary split sets aside before anything else. */
    public long dueThisCycle(User user, LocalDate today) {
        return Math.round(CardMath.dueThisCycle(cardsFor(user, today), today));
    }

    public List<CardMath.Notice> nudgesFor(User user, LocalDate today) {
        return CardMath.nudges(cardsFor(user, today), today);
    }

    // ── API ──────────────────────────────────────────────────────────────────

    public record CardView(Long id, String name, String last4, Double limit, Double bill, Double minimum,
                           String dueDate, String statementDate, Double paid, Double left, String status,
                           Long daysLeft, Double utilisation, Double interestPerMonth, String source) {}

    public record Overview(List<CardView> cards, double totalDue, Double utilisation, String nextDue) {}

    @PreAuthorize("hasAuthority('READ_OWN_NET_WORTH')")
    public Overview overview() {
        User user = currentUser();
        LocalDate today = LocalDate.now(INDIA);
        Map<Long, String> sources = new HashMap<>();
        for (CreditCard c : cards.findByUserOrderByIdAsc(user)) sources.put(c.getId(), c.getSource());
        List<CardView> views = new ArrayList<>();
        double due = 0, owed = 0, limits = 0;
        LocalDate next = null;
        for (CardMath.Card c : cardsFor(user, today)) {
            CardMath.View v = CardMath.view(c, today);
            views.add(new CardView(c.id(), c.name(), c.last4(), c.limit(), c.bill(), c.minimum(),
                    c.dueDate() == null ? null : c.dueDate().toString(),
                    c.statementDate() == null ? null : c.statementDate().toString(),
                    c.paid(), v.left(), v.status().name(), v.daysLeft(), v.utilisation(), v.interestPerMonth(), sources.get(c.id())));
            if (v.status() != CardMath.Status.PAID && v.status() != CardMath.Status.NO_BILL) {
                due += v.left();
                if (v.status() == CardMath.Status.DUE && (next == null || c.dueDate().isBefore(next))) next = c.dueDate();
            }
            if (c.limit() != null && c.limit() > 0) { limits += c.limit(); owed += v.left(); }
        }
        Double use = limits > 0 ? Math.round(owed / limits * 1000) / 1000.0 : null;
        return new Overview(views, Math.round(due), use, next == null ? null : next.toString());
    }

    /** Add a card, or correct one: the bill, the limit, the due date. */
    @Transactional
    @PreAuthorize("hasAuthority('WRITE_OWN_LIABILITIES')")
    public Overview save(Long id, Map<String, Object> body) {
        User user = currentUser();
        CreditCard c = id == null ? new CreditCard() : own(id, user);
        if (id == null) {
            if (cards.findByUserOrderByIdAsc(user).size() >= MAX_CARDS) throw new BadRequestException("That's the most cards FinTwin keeps");
            c.setUser(user);
            c.setSource(CreditCard.MANUAL);
        }
        String name = str(body.get("name"));
        if (name != null) {
            if (name.length() > 60) throw new BadRequestException("Name is too long");
            c.setName(name);
        }
        if (c.getName() == null || c.getName().isBlank()) throw new BadRequestException("Give the card a name, like \"HDFC Millennia\"");
        if (body.containsKey("last4")) {
            String l = str(body.get("last4"));
            if (l != null && !l.matches("\\d{4}")) throw new BadRequestException("Only the last 4 digits");
            c.setLast4(l);
        }
        if (body.containsKey("limit")) c.setCreditLimit(money(body.get("limit"), "limit"));
        boolean newBill = false;
        if (body.containsKey("bill")) {
            BigDecimal bill = money(body.get("bill"), "bill");
            newBill = c.getBillAmount() == null || bill == null || bill.compareTo(c.getBillAmount()) != 0;
            c.setBillAmount(bill);
        }
        if (body.containsKey("minimum")) c.setMinimumDue(money(body.get("minimum"), "minimum"));
        if (body.containsKey("dueDate")) {
            String d = str(body.get("dueDate"));
            LocalDate due;
            try {
                due = d == null ? null : LocalDate.parse(d);
            } catch (Exception e) {
                throw new BadRequestException("Due date should look like 2026-12-12");
            }
            newBill |= !Objects.equals(due, c.getDueDate());
            c.setDueDate(due);
        }
        if (c.getMinimumDue() != null && c.getBillAmount() != null && c.getMinimumDue().compareTo(c.getBillAmount()) > 0) {
            throw new BadRequestException("The minimum can't be more than the bill");
        }
        if (newBill && c.getBillAmount() != null) {
            // A new bill starts a new cycle
            c.setStatementDate(LocalDate.now(INDIA));
            c.setPaidAmount(BigDecimal.ZERO);
        }
        c.setUpdatedAt(LocalDateTime.now());
        cards.save(c);
        return overview();
    }

    /** "I paid it": the full bill, or an amount. */
    @Transactional
    @PreAuthorize("hasAuthority('WRITE_OWN_LIABILITIES')")
    public Overview markPaid(Long id, Double amount) {
        User user = currentUser();
        CreditCard c = own(id, user);
        if (c.getBillAmount() == null) throw new BadRequestException("There's no bill on this card yet");
        double already = c.getPaidAmount() == null ? 0 : c.getPaidAmount().doubleValue();
        double pay = amount == null ? Math.max(0, c.getBillAmount().doubleValue() - already) : amount;
        if (pay <= 0 || pay > 10_000_000) throw new BadRequestException("Enter the amount you paid");
        c.setPaidAmount(BigDecimal.valueOf(already + pay));
        c.setLastPaidOn(LocalDate.now(INDIA));
        c.setLastPaidAmount(BigDecimal.valueOf(pay));
        c.setUpdatedAt(LocalDateTime.now());
        cards.save(c);
        return overview();
    }

    @Transactional
    @PreAuthorize("hasAuthority('WRITE_OWN_LIABILITIES')")
    public void delete(Long id) {
        cards.delete(own(id, currentUser()));
    }

    private CreditCard own(Long id, User user) {
        CreditCard c = cards.findById(id).orElseThrow(() -> new NotFoundException("Card not found"));
        if (!c.getUser().getId().equals(user.getId())) throw new NotFoundException("Card not found");
        return c;
    }

    private User currentUser() {
        return users.findByEmail(SecurityUtils.getCurrentUserEmail()).orElseThrow(() -> new NotFoundException("User not found"));
    }

    private static Double d(BigDecimal v) {
        return v == null ? null : v.doubleValue();
    }

    private static String str(Object o) {
        if (o == null) return null;
        String s = o.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static BigDecimal money(Object o, String what) {
        if (o == null || (o instanceof String s && s.isBlank())) return null;
        double v;
        try {
            v = o instanceof Number n ? n.doubleValue() : Double.parseDouble(o.toString().replace(",", ""));
        } catch (NumberFormatException e) {
            throw new BadRequestException("The " + what + " should be a number");
        }
        if (v < 0 || v > 100_000_000) throw new BadRequestException("The " + what + " looks wrong");
        return BigDecimal.valueOf(v);
    }
}
