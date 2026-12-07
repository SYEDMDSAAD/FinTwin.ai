package com.fintwin.model;

import com.fintwin.security.EncryptedBigDecimalConverter;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** One month's instalment of a recurring goal contribution (V34). */
@Entity
@Table(name = "goal_contribution")
@Getter
@Setter
@NoArgsConstructor
public class GoalContribution {

    public static final String MATCHED = "MATCHED";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String SKIPPED = "SKIPPED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "goal_id", nullable = false)
    private FinancialGoal goal;

    @Column(name = "source_key", nullable = false, length = 40)
    private String sourceKey;

    /** "2026-11" */
    @Column(nullable = false, length = 7)
    private String month;

    @Convert(converter = EncryptedBigDecimalConverter.class)
    @Column(nullable = false, columnDefinition = "TEXT")
    private BigDecimal amount;

    @Column(nullable = false, length = 12)
    private String status;

    @Column(name = "transaction_id")
    private Long transactionId;

    /** The matched debit lowered the month's measured savings (an investment, not a transfer to oneself). */
    @Column(name = "counted_in_savings", nullable = false)
    private Boolean countedInSavings = false;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();
}
