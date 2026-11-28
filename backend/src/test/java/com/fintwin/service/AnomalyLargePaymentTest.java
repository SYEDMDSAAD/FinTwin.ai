package com.fintwin.service;

import com.fintwin.dto.AnomalyDTO;
import com.fintwin.model.Transaction;
import com.fintwin.model.User;
import com.fintwin.repository.*;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** "Large payment" is for surprises: rent, EMIs, bills and investments are big by design. */
class AnomalyLargePaymentTest {

    static Transaction t(long id, int daysAgo, double amount, String merchant, String category) {
        Transaction x = new Transaction();
        x.setId(id);
        x.setDate(LocalDate.now().minusDays(daysAgo));
        x.setAmount(-amount);
        x.setMerchant(merchant);
        x.setCategory(category);
        return x;
    }

    @Test
    void rentAndInvestmentsAreNotFlaggedButASurprisePurchaseIs() {
        List<Transaction> rows = new ArrayList<>();
        for (int i = 0; i < 40; i++) rows.add(t(i, i, 300 + i, "Cafe " + (i % 7), "Food"));
        rows.add(t(100, 3, 18_000, "Paid to Sunita Deshpande", "Rent"));
        rows.add(t(101, 4, 15_000, "Groww lumpsum", "Investments"));
        rows.add(t(102, 5, 13_000, "Croma", "Shopping"));

        TransactionRepository txns = mock(TransactionRepository.class);
        DismissedAnomalyRepository dismissed = mock(DismissedAnomalyRepository.class);
        when(txns.findLatestThreeMonthsTransactions(anyLong())).thenReturn(rows);
        when(dismissed.findByUser(any())).thenReturn(List.of());
        AnomalyService service = new AnomalyService(txns, mock(UserRepository.class), dismissed, mock(AnomalyFeedbackRepository.class));

        User user = mock(User.class);
        when(user.getId()).thenReturn(7L);
        List<AnomalyDTO> large = service.detectFor(user).stream().filter(a -> "large_transaction".equals(a.getType())).toList();
        assertThat(large).extracting(AnomalyDTO::getMerchant).containsExactly("Croma");
    }
}
