CREATE TABLE payment_transaction (
    idempotency_key           VARCHAR(120) PRIMARY KEY,
    transaction_id            VARCHAR(36)  NOT NULL,
    amount                    NUMERIC(19, 2) NOT NULL,
    currency                  VARCHAR(3)   NOT NULL,
    merchant_id               VARCHAR(80)  NOT NULL,
    card_token                VARCHAR(80)  NOT NULL,
    status                    VARCHAR(32)  NOT NULL,
    authorization_code        VARCHAR(80),
    capture_id                VARCHAR(80),
    refund_id                 VARCHAR(80),
    capture_idempotency_key   VARCHAR(120),
    refund_idempotency_key    VARCHAR(120),
    failure_reason            VARCHAR(40)
);

CREATE TABLE processed_command (
    command_id         VARCHAR(240) PRIMARY KEY,
    result_kind        VARCHAR(20)  NOT NULL,
    transaction_id     VARCHAR(36)  NOT NULL,
    payment_key        VARCHAR(120) NOT NULL,
    status             VARCHAR(32)  NOT NULL,
    authorization_code VARCHAR(80),
    capture_id         VARCHAR(80),
    refund_id          VARCHAR(80),
    failure_reason     VARCHAR(40),
    amount             NUMERIC(19, 2) NOT NULL,
    currency           VARCHAR(3)   NOT NULL,
    merchant_id        VARCHAR(80)  NOT NULL
);

CREATE TABLE gateway_ledger (
    authorization_key         VARCHAR(120) PRIMARY KEY,
    card_token                VARCHAR(80),
    completed                 BOOLEAN      NOT NULL,
    approved                  BOOLEAN      NOT NULL,
    authorization_code        VARCHAR(80),
    decline_reason            VARCHAR(80),
    authorization_count       INTEGER      NOT NULL,
    captured                  BOOLEAN      NOT NULL,
    refunded                  BOOLEAN      NOT NULL,
    capture_id                VARCHAR(80),
    refund_id                 VARCHAR(80),
    capture_count             INTEGER      NOT NULL,
    refund_count              INTEGER      NOT NULL,
    capture_idempotency_key   VARCHAR(120),
    refund_idempotency_key    VARCHAR(120)
);
