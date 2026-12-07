package com.fintwin.util;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/** Bill and payment messages in the shapes Indian card issuers send. */
class CardBillParserTest {

    static final LocalDate RECEIVED = LocalDate.of(2026, 11, 22);

    static CardBillParser.Bill bill(String text) {
        var p = CardBillParser.parse("", text, RECEIVED);
        assertThat(p).as(text).isPresent();
        assertThat(p.get()).isInstanceOf(CardBillParser.Bill.class);
        return (CardBillParser.Bill) p.get();
    }

    @Test
    void hdfcStyleStatement() {
        var b = bill("Your HDFC Bank Credit Card XX4821 statement is generated. Total Amt Due: Rs 18,400.00, Min Amt Due: Rs 920.00, Due Date: 12-Dec-2026");
        assertThat(b.last4()).isEqualTo("4821");
        assertThat(b.total()).isEqualTo(18400.0);
        assertThat(b.minimum()).isEqualTo(920.0);
        assertThat(b.dueDate()).isEqualTo(LocalDate.of(2026, 12, 12));
        assertThat(b.statementDate()).isEqualTo(RECEIVED);
    }

    @Test
    void paymentIsDueStyle() {
        var b = bill("Payment of Rs.9,860.50 is due on 15/12/2026 for your ICICI Bank Credit Card XX5678. Minimum amount due Rs 493");
        assertThat(b.total()).isEqualTo(9860.5);
        assertThat(b.minimum()).isEqualTo(493.0);
        assertThat(b.dueDate()).isEqualTo(LocalDate.of(2026, 12, 15));
        assertThat(b.last4()).isEqualTo("5678");
    }

    @Test
    void sbiCardStyleWithOrdinalDate() {
        var b = bill("SBI Card ending 4321: Total Amount Due Rs. 5,230.50, Min. Amt. Due Rs.261.53. Pay by 5th Dec 2026 to avoid charges.");
        assertThat(b.total()).isEqualTo(5230.5);
        assertThat(b.minimum()).isEqualTo(261.53);
        assertThat(b.dueDate()).isEqualTo(LocalDate.of(2026, 12, 5));
    }

    @Test
    void theMinimumIsNeverReadAsTheTotal() {
        var b = bill("Credit Card XX1111: Minimum Amount Due INR 500, Total Amount Due INR 10,000, due by 10-12-2026");
        assertThat(b.total()).isEqualTo(10000.0);
        assertThat(b.minimum()).isEqualTo(500.0);
    }

    @Test
    void aPaymentNoteIsAPayment() {
        var p = CardBillParser.parse("", "We have received payment of Rs 18,400.00 towards your HDFC Bank Credit Card XX4821. Thank you.", RECEIVED);
        assertThat(p).isPresent();
        assertThat(p.get()).isEqualTo(new CardBillParser.Payment("4821", 18400.0, RECEIVED));
        var q = CardBillParser.parse("", "Payment of INR 5,000 has been received on your Axis Bank Credit Card XX7702.", RECEIVED);
        assertThat(q.get()).isEqualTo(new CardBillParser.Payment("7702", 5000.0, RECEIVED));
    }

    @Test
    void ignoresWhatIsNotABill() {
        // a purchase, an OTP, a debit card, an offer, a due date far away
        assertThat(CardBillParser.parse("", "Rs 2,840 spent on HDFC Bank Credit Card XX4821 at SWIGGY on 22-11-26", RECEIVED)).isEmpty();
        assertThat(CardBillParser.parse("", "OTP 123456 for payment of Rs 500 on Credit Card XX4821, due by 12-12-2026", RECEIVED)).isEmpty();
        assertThat(CardBillParser.parse("", "Debit Card XX1234: amount due Rs 500 due on 12-12-2026", RECEIVED)).isEmpty();
        assertThat(CardBillParser.parse("", "Your Credit Card XX4821 is eligible for an offer: total amount due Rs 0", RECEIVED)).isEmpty();
        assertThat(CardBillParser.parse("", "Credit Card XX4821 Total Amount Due Rs 100 due on 12-12-2029", RECEIVED)).isEmpty();
        assertThat(CardBillParser.parse("", "Your account XX1234 is credited with Rs 72,000 salary", RECEIVED)).isEmpty();
    }
}
