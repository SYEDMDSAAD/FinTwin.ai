package com.fintwin.util;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the credit-card messages that aren't transactions: the bill
 * ("Total amount due Rs 18,400, minimum Rs 920, due on 12-Dec-26") and the
 * bank's note that a bill payment arrived. {@link BankAlertParser} refuses
 * both on purpose (a bill isn't spending), so the card agent reads them here.
 *
 * Only figures leave this class: the message text is never stored.
 */
public final class CardBillParser {

    private CardBillParser() {}

    public sealed interface Parsed permits Bill, Payment {}

    /** A statement: what's owed, the least that avoids a late fee, and by when. */
    public record Bill(String last4, double total, Double minimum, LocalDate dueDate, LocalDate statementDate) implements Parsed {}

    /** The card issuer confirming a bill payment arrived. */
    public record Payment(String last4, double amount, LocalDate date) implements Parsed {}

    private static final String AMT = "(?:rs\\.?|inr|₹)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)";

    private static final Pattern CARD = Pattern.compile("(?i)credit\\s*card|\\bcard\\b\\s*(?:no\\.?|number|ending|xx|\\*|x{2,})|\\bcc\\b|\\b(?:sbi|onecard|amex) card\\b");
    private static final Pattern DEBIT_CARD = Pattern.compile("(?i)debit\\s*card");

    private static final Pattern MINIMUM = Pattern.compile(
            "(?i)\\b(?:min(?:imum)?\\.?\\s*(?:amount|amt)\\.?\\s*(?:due|payable)|min(?:imum)?\\.?\\s*due|mad)\\b\\W{0,12}" + AMT);
    private static final Pattern TOTAL = Pattern.compile(
            "(?i)\\b(?:total\\s*(?:amount|amt)\\.?\\s*(?:due|payable)|total\\s*(?:due|outstanding)|tad|statement\\s*(?:amount|balance|outstanding)"
            + "|(?<!min\\.\\s{0,2})(?<!minimum\\s{0,2})(?<!min\\s{0,2})amount\\s*due|amt\\.?\\s*due)\\b\\W{0,12}" + AMT);
    // "Payment of Rs 18,400 is due on 12/12/26"
    private static final Pattern PAYMENT_IS_DUE = Pattern.compile("(?i)\\b(?:payment|bill)\\s*of\\s*" + AMT + "[^.]{0,40}?\\bdue\\b");

    private static final String DATE = "(\\d{4}-\\d{2}-\\d{2}|\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}"
            + "|\\d{1,2}(?:st|nd|rd|th)?[\\s-]?(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*[\\s,-]{0,2}\\d{2,4})";
    private static final Pattern DUE_DATE = Pattern.compile(
            "(?i)\\b(?:payment\\s*)?(?:due\\s*(?:date|on|by)?|pay\\s*by|on\\s*or\\s*before)\\W{0,8}(?:is\\s*)?" + DATE);

    private static final Pattern PAID = Pattern.compile(
            "(?i)(?:payment|amount)\\s*of\\s*" + AMT + "[^.]{0,80}?\\b(?:received|credited|has been received|is received|successfully)\\b"
            + "|\\b(?:received|thank you for (?:the|your))\\s*(?:a\\s*)?payment\\s*of\\s*" + AMT);
    private static final Pattern NOT_A_BILL = Pattern.compile(
            "(?i)\\b(otp|one[- ]time password|declined|failed|unsuccessful|reversed|reversal|refund|emi conversion|pre-?approved|eligible for|offer)\\b");

    private static final Pattern LAST4 = Pattern.compile(
            "(?i)(?:card|a/c|acct)(?:\\s*(?:no\\.?|number|ending(?:\\s*(?:with|in))?))?\\s*[:#]?\\s*(?:[x*•.]{0,12})\\s*(\\d{4})\\b"
            + "|[xX*•]{2,}(\\d{3,6})\\b");

    private static final List<DateTimeFormatter> FORMATS = List.of(
            fmt("yyyy-MM-dd"), fmt("d/M/uuuu"), fmt("d-M-uuuu"), fmt("d/M/uu"), fmt("d-M-uu"),
            fmt("d-MMM-uuuu"), fmt("d-MMM-uu"), fmt("d MMM uuuu"), fmt("d MMM uu"), fmt("dMMMuu"), fmt("dMMMuuuu"),
            fmt("d MMMM uuuu"), fmt("d-MMMM-uuuu"), fmt("d MMM, uuuu"), fmt("d MMMM, uuuu"));

    private static DateTimeFormatter fmt(String p) {
        return new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(p).toFormatter(Locale.ENGLISH);
    }

    /**
     * @param received when the message arrived: the statement date, and the
     *                 anchor that rejects a misread due date
     */
    public static Optional<Parsed> parse(String subject, String body, LocalDate received) {
        String text = ((subject == null ? "" : subject + " \n ") + (body == null ? "" : body)).replaceAll("\\s+", " ");
        if (text.isBlank() || !CARD.matcher(text).find() || DEBIT_CARD.matcher(text).find()) return Optional.empty();
        if (NOT_A_BILL.matcher(text).find()) return Optional.empty();
        String last4 = last4(text);

        Matcher paid = PAID.matcher(text);
        if (paid.find()) {
            Double amount = amount(paid.group(1) != null ? paid.group(1) : paid.group(2));
            // A payment note has no "due": a reminder that mentions one is a bill
            if (amount != null && amount > 0 && !DUE_DATE.matcher(text).find()) {
                return Optional.of(new Payment(last4, amount, received));
            }
        }

        Double minimum = first(MINIMUM, text);
        Double total = first(TOTAL, text);
        if (total == null) total = first(PAYMENT_IS_DUE, text);
        LocalDate due = dueDate(text, received);
        if (total == null || total <= 0 || due == null) return Optional.empty();
        if (minimum != null && (minimum <= 0 || minimum > total)) minimum = null;
        return Optional.of(new Bill(last4, total, minimum, due, received));
    }

    private static Double first(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? amount(m.group(1)) : null;
    }

    private static Double amount(String raw) {
        if (raw == null) return null;
        try {
            return Double.parseDouble(raw.replace(",", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static LocalDate dueDate(String text, LocalDate received) {
        Matcher m = DUE_DATE.matcher(text);
        while (m.find()) {
            String raw = m.group(1).replaceAll("(?i)(\\d)(st|nd|rd|th)", "$1").replaceAll("(?i)sept", "Sep")
                    .replaceAll("\\s+", " ").trim();
            for (DateTimeFormatter f : FORMATS) {
                try {
                    LocalDate d = LocalDate.parse(raw, f);
                    // Bills fall due a few weeks after the statement; anything else is a misread
                    if (received == null || (!d.isBefore(received.minusDays(10)) && !d.isAfter(received.plusDays(60)))) return d;
                } catch (Exception ignored) {
                    // next format
                }
            }
        }
        return null;
    }

    private static String last4(String text) {
        Matcher m = LAST4.matcher(text);
        while (m.find()) {
            String d = m.group(1) != null ? m.group(1) : m.group(2);
            if (d != null) return d.length() > 4 ? d.substring(d.length() - 4) : d;
        }
        return null;
    }
}
