-- ─── V35: credit cards ──────────────────────────────────────────────────────
-- One row per card: the latest bill the card agent read from a bank SMS or
-- alert email (or the user typed), and what's been paid towards it. Amounts
-- are encrypted by the entity converters, hence TEXT. Only the last four
-- digits are kept; FinTwin never asks for a card number, CVV or login.

CREATE TABLE IF NOT EXISTS credit_card (
    id               BIGSERIAL PRIMARY KEY,
    user_id          BIGINT      NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name             VARCHAR(60) NOT NULL,          -- "HDFC Bank card"
    last4            VARCHAR(4),
    credit_limit     TEXT,                          -- encrypted BigDecimal
    bill_amount      TEXT,                          -- encrypted: total due this cycle
    minimum_due      TEXT,                          -- encrypted
    due_date         DATE,
    statement_date   DATE,
    paid_amount      TEXT,                          -- encrypted: paid towards this bill
    last_paid_on     DATE,
    last_paid_amount TEXT,                          -- encrypted: to ignore the same note twice
    source           VARCHAR(12) NOT NULL DEFAULT 'MANUAL',   -- ALERT | MANUAL
    created_at       TIMESTAMP   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMP   NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_credit_card_user ON credit_card (user_id);
