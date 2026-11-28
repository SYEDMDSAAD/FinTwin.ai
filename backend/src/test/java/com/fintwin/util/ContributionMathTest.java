package com.fintwin.util;

import com.fintwin.model.Transaction;
import com.fintwin.util.ContributionMath.*;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class ContributionMathTest {

    static final LocalDate TODAY = LocalDate.of(2026, 11, 20);

    static Plan plan(String hint, int day) {
        return new Plan("plan:1", 10L, "Goa trip", 5000, day, LocalDate.of(2026, 9, 1), hint, true);
    }

    static Transaction debit(long id, LocalDate date, double amount, String merchant, String category) {
        Transaction t = new Transaction();
        t.setId(id);
        t.setDate(date);
        t.setAmount(-amount);
        t.setMerchant(merchant);
        t.setCategory(category);
        return t;
    }

    @Test
    void dueMonthsStopAtTodayAndTheStartDateAndSkipRecordedOnes() {
        List<Due> due = ContributionMath.dueWithoutRecord(List.of(plan(null, 5)),
                Set.of(ContributionMath.recordKey("plan:1", YearMonth.of(2026, 10))), TODAY);
        assertThat(due).extracting(Due::month).containsExactly(YearMonth.of(2026, 9), YearMonth.of(2026, 11));

        // the 25th hasn't come yet this month
        assertThat(ContributionMath.dueWithoutRecord(List.of(plan(null, 25)), Set.of(), TODAY))
                .extracting(Due::month).containsExactly(YearMonth.of(2026, 9), YearMonth.of(2026, 10));
    }

    @Test
    void aShortMonthUsesItsLastDay() {
        assertThat(ContributionMath.dueDate(31, YearMonth.of(2026, 2))).isEqualTo(LocalDate.of(2026, 2, 28));
    }

    @Test
    void withAHintTheDebitMustNameItAndBeCloseInAmount() {
        Due d = new Due(plan("rd account", 5), YearMonth.of(2026, 11), LocalDate.of(2026, 11, 5));
        var m = ContributionMath.match(List.of(d), List.of(
                debit(1, LocalDate.of(2026, 11, 5), 5000, "Swiggy", "Food"),
                debit(2, LocalDate.of(2026, 11, 6), 5050, "To RD ACCOUNT 3321", "Other")), Set.of());
        assertThat(m).singleElement().satisfies(x -> {
            assertThat(x.transactionId()).isEqualTo(2);
            assertThat(x.amount()).isEqualTo(5050);
            assertThat(x.countedInSavings()).isTrue();
        });
    }

    @Test
    void withoutAHintOnlyASavingLookingDebitOfTheExactAmountCounts() {
        Due d = new Due(plan(null, 5), YearMonth.of(2026, 11), LocalDate.of(2026, 11, 5));
        // a same-sized bill is not a contribution
        assertThat(ContributionMath.match(List.of(d),
                List.of(debit(1, LocalDate.of(2026, 11, 5), 5000, "BESCOM", "Utilities")), Set.of())).isEmpty();
        var m = ContributionMath.match(List.of(d),
                List.of(debit(2, LocalDate.of(2026, 11, 4), 5000, "Groww SIP", "Investments")), Set.of());
        assertThat(m).singleElement().satisfies(x -> assertThat(x.countedInSavings()).isTrue());
    }

    @Test
    void aTransferToOneselfIsMatchedButNotAddedBack() {
        Due d = new Due(plan(null, 5), YearMonth.of(2026, 11), LocalDate.of(2026, 11, 5));
        var m = ContributionMath.match(List.of(d),
                List.of(debit(3, LocalDate.of(2026, 11, 5), 5000, "Own account transfer", "Transfer")), Set.of());
        assertThat(m).singleElement().satisfies(x -> assertThat(x.countedInSavings()).isFalse());
    }

    @Test
    void aDebitPaysOneInstalmentOnlyAndOutsideTheWindowNone() {
        Plan p = plan("rd", 5);
        List<Due> due = List.of(new Due(p, YearMonth.of(2026, 10), LocalDate.of(2026, 10, 5)),
                                new Due(p, YearMonth.of(2026, 11), LocalDate.of(2026, 11, 5)));
        var m = ContributionMath.match(due, List.of(debit(1, LocalDate.of(2026, 11, 5), 5000, "RD", "Other")), Set.of());
        assertThat(m).singleElement().satisfies(x -> assertThat(x.due().month()).isEqualTo(YearMonth.of(2026, 11)));
        assertThat(ContributionMath.match(due, List.of(debit(1, LocalDate.of(2026, 11, 5), 5000, "RD", "Other")), Set.of(1L))).isEmpty();
        assertThat(ContributionMath.match(List.of(due.get(1)),
                List.of(debit(4, LocalDate.of(2026, 11, 15), 5000, "RD", "Other")), Set.of())).isEmpty();
    }

    @Test
    void theUserIsAskedOnlyAfterTheGraceDaysAndNotAboutOldMonthsOrSips() {
        Plan p = plan(null, 18);
        Plan sip = new Plan("sip:2", 10L, "Goa trip", 2000, 10, LocalDate.of(2026, 9, 1), null, false);
        List<Due> due = List.of(
                new Due(p, YearMonth.of(2026, 9), LocalDate.of(2026, 9, 18)),
                new Due(p, YearMonth.of(2026, 10), LocalDate.of(2026, 10, 18)),
                new Due(p, YearMonth.of(2026, 11), LocalDate.of(2026, 11, 18)),
                new Due(sip, YearMonth.of(2026, 11), LocalDate.of(2026, 11, 10)));
        assertThat(ContributionMath.toAsk(due, TODAY)).extracting(Due::month).containsExactly(YearMonth.of(2026, 10));
        assertThat(ContributionMath.toAsk(due, TODAY.plusDays(1))).extracting(Due::month)
                .containsExactly(YearMonth.of(2026, 10), YearMonth.of(2026, 11));
    }

    @Test
    void countingSplitsMatchedConfirmedAndSkipped() {
        YearMonth nov = YearMonth.of(2026, 11);
        Counted c = ContributionMath.count(List.of(
                new Row(10, nov, 5000, "MATCHED", true),
                new Row(11, nov, 3000, "MATCHED", false),
                new Row(10, YearMonth.of(2026, 10), 5000, "CONFIRMED", false),
                new Row(10, YearMonth.of(2026, 9), 5000, "SKIPPED", false)));
        assertThat(c.earmarks().get(nov)).containsEntry(10L, 5000.0).containsEntry(11L, 3000.0);
        assertThat(c.addBack()).containsOnly(Map.entry(nov, 5000.0));
        assertThat(c.onTop()).containsOnly(Map.entry(10L, 5000.0));
    }

    @Test
    void earmarkMapsAddUp() {
        YearMonth nov = YearMonth.of(2026, 11);
        var merged = ContributionMath.merge(Map.of(nov, Map.of(1L, 100.0)), Map.of(nov, Map.of(1L, 50.0, 2L, 10.0)));
        assertThat(merged.get(nov)).containsEntry(1L, 150.0).containsEntry(2L, 10.0);
    }
}
