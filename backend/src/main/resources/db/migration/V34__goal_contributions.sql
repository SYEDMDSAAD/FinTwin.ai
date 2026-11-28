-- ─── V34: recurring goal contributions ──────────────────────────────────────
-- A standing plan ("₹5,000 into the Goa goal on the 5th") and one row per
-- instalment: MATCHED to a bank debit by the contributions agent, CONFIRMED by
-- the user when it went out some way FinTwin can't see, or SKIPPED. Goal-linked
-- SIPs produce instalment rows too (source_key 'sip:<id>'). Amounts and the
-- payee hint are encrypted by the entity converters, hence TEXT.

CREATE TABLE IF NOT EXISTS goal_contribution_plan (
    id            BIGSERIAL PRIMARY KEY,
    user_id       BIGINT    NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    goal_id       BIGINT    NOT NULL REFERENCES financial_goal(id) ON DELETE CASCADE,
    amount        TEXT      NOT NULL,   -- encrypted BigDecimal, per month
    day_of_month  INT       NOT NULL CHECK (day_of_month BETWEEN 1 AND 31),
    payee_hint    TEXT,                 -- encrypted: words the bank debit carries
    starts_on     DATE      NOT NULL,
    active        BOOLEAN   NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMP NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_goal_contribution_plan_user ON goal_contribution_plan (user_id);
-- One running plan per goal.
CREATE UNIQUE INDEX IF NOT EXISTS uq_goal_contribution_plan_goal ON goal_contribution_plan (goal_id) WHERE active;

CREATE TABLE IF NOT EXISTS goal_contribution (
    id                 BIGSERIAL   PRIMARY KEY,
    user_id            BIGINT      NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    goal_id            BIGINT      NOT NULL REFERENCES financial_goal(id) ON DELETE CASCADE,
    source_key         VARCHAR(40) NOT NULL,   -- 'plan:<id>' or 'sip:<id>'
    month              VARCHAR(7)  NOT NULL,   -- '2026-11'
    amount             TEXT        NOT NULL,   -- encrypted BigDecimal
    status             VARCHAR(12) NOT NULL,   -- MATCHED | CONFIRMED | SKIPPED
    transaction_id     BIGINT,                 -- the matched debit; no FK, imports may replace rows
    counted_in_savings BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at         TIMESTAMP   NOT NULL DEFAULT now(),
    CONSTRAINT uq_goal_contribution UNIQUE (user_id, source_key, month)
);
CREATE INDEX IF NOT EXISTS idx_goal_contribution_user ON goal_contribution (user_id);
