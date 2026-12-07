package com.fintwin.model;

import com.fintwin.security.EncryptedBigDecimalConverter;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** A credit card's current bill and what's been paid towards it (V35). */
@Entity
@Table(name = "credit_card")
@Getter
@Setter
@NoArgsConstructor
public class CreditCard {

    public static final String ALERT = "ALERT";
    public static final String MANUAL = "MANUAL";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(nullable = false, length = 60)
    private String name;

    @Column(length = 4)
    private String last4;

    @Convert(converter = EncryptedBigDecimalConverter.class)
    @Column(name = "credit_limit", columnDefinition = "TEXT")
    private BigDecimal creditLimit;

    @Convert(converter = EncryptedBigDecimalConverter.class)
    @Column(name = "bill_amount", columnDefinition = "TEXT")
    private BigDecimal billAmount;

    @Convert(converter = EncryptedBigDecimalConverter.class)
    @Column(name = "minimum_due", columnDefinition = "TEXT")
    private BigDecimal minimumDue;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(name = "statement_date")
    private LocalDate statementDate;

    @Convert(converter = EncryptedBigDecimalConverter.class)
    @Column(name = "paid_amount", columnDefinition = "TEXT")
    private BigDecimal paidAmount;

    @Column(name = "last_paid_on")
    private LocalDate lastPaidOn;

    @Convert(converter = EncryptedBigDecimalConverter.class)
    @Column(name = "last_paid_amount", columnDefinition = "TEXT")
    private BigDecimal lastPaidAmount;

    @Column(nullable = false, length = 12)
    private String source = MANUAL;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();
}
