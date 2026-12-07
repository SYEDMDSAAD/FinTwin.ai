package com.fintwin.util;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CardMathTest {

    static final LocalDate TODAY = LocalDate.of(2026, 12, 8);

    static CardMath.Card card(double bill, Double min, int dueIn, double paid, Double limit) {
        return new CardMath.Card(1, "HDFC Bank card", "4821", limit, bill, min, TODAY.plusDays(dueIn), TODAY.minusDays(16), paid);
    }

    @Test
    void statusFollowsWhatWasPaidAndWhen() {
        assertThat(CardMath.view(card(18400, 920.0, 4, 0, null), TODAY).status()).isEqualTo(CardMath.Status.DUE);
        assertThat(CardMath.view(card(18400, 920.0, 4, 18400, null), TODAY).status()).isEqualTo(CardMath.Status.PAID);
        assertThat(CardMath.view(card(18400, 920.0, 4, 18399.5, null), TODAY).status()).isEqualTo(CardMath.Status.PAID);
        assertThat(CardMath.view(card(18400, 920.0, -2, 920, null), TODAY).status()).isEqualTo(CardMath.Status.PART_PAID);
        assertThat(CardMath.view(card(18400, 920.0, -2, 0, null), TODAY).status()).isEqualTo(CardMath.Status.OVERDUE);
        assertThat(CardMath.view(new CardMath.Card(1, "X", null, 50000.0, null, null, null, null, 0), TODAY).status())
                .isEqualTo(CardMath.Status.NO_BILL);
    }

    @Test
    void utilisationIsWhatsLeftOverTheLimit() {
        var v = CardMath.view(card(31200, 1560.0, 12, 0, 50000.0), TODAY);
        assertThat(v.utilisation()).isEqualTo(0.624);
        assertThat(CardMath.view(card(31200, 1560.0, 12, 31200, 50000.0), TODAY).utilisation()).isEqualTo(0.0);
    }

    @Test
    void remindsInTheLastFiveDaysWithTheCostOfTheMinimum() {
        List<CardMath.Notice> n = CardMath.nudges(List.of(card(18400, 920.0, 4, 0, 150000.0)), TODAY);
        assertThat(n).hasSize(1);
        assertThat(n.get(0).type()).isEqualTo("warning");
        assertThat(n.get(0).message()).isEqualTo("HDFC Bank card ending 4821: ₹18,400 due in 4 days (12 Dec)."
                + " Paying only the ₹920 minimum would leave ₹17,480 costing about ₹612 a month in interest.");
        assertThat(CardMath.nudges(List.of(card(18400, 920.0, 9, 0, 150000.0)), TODAY)).isEmpty();
        assertThat(CardMath.nudges(List.of(card(18400, 920.0, 1, 0, null)), TODAY).get(0).type()).isEqualTo("warning");
    }

    @Test
    void overdueAndPartPaidAreSaidPlainly() {
        assertThat(CardMath.nudges(List.of(card(18400, 920.0, -2, 0, null)), TODAY).get(0).message())
                .startsWith("HDFC Bank card ending 4821: the 6 Dec bill wasn't paid. Pay at least the ₹920 minimum today");
        assertThat(CardMath.nudges(List.of(card(18400, 920.0, -2, 920, null)), TODAY).get(0).message())
                .contains("₹17,480 of the bill is still unpaid").contains("₹612 a month");
        // a week later, the part-paid reminder has done its job
        assertThat(CardMath.nudges(List.of(card(18400, 920.0, -9, 920, null)), TODAY)).isEmpty();
    }

    @Test
    void flagsHighUseOnlyAboveThirtyPercent() {
        assertThat(CardMath.nudges(List.of(card(31200, 1560.0, 12, 0, 50000.0)), TODAY))
                .extracting(CardMath.Notice::message)
                .containsExactly("HDFC Bank card ending 4821 is using 62% of its ₹50,000 limit. Above about 30% can lower your credit score.");
        assertThat(CardMath.nudges(List.of(card(9000, 450.0, 12, 0, 50000.0)), TODAY)).isEmpty();
    }

    @Test
    void theSalarySplitSetsAsideBillsDueThisCycle() {
        List<CardMath.Card> cards = List.of(
                card(18400, 920.0, 4, 400, null),      // due soon, part paid: 18,000
                card(9860, 493.0, -3, 0, null),        // overdue: 9,860
                card(5000, 250.0, 2, 5000, null),      // paid
                card(7000, 350.0, 40, 0, null));       // next salary's
        assertThat(CardMath.dueThisCycle(cards, TODAY)).isEqualTo(27860.0);
    }
}
