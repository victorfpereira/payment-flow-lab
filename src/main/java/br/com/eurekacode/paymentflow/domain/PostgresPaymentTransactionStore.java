package br.com.eurekacode.paymentflow.domain;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PostgresPaymentTransactionStore implements PaymentTransactionStore {

	private final JdbcTemplate jdbcTemplate;

	public PostgresPaymentTransactionStore(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	@Override
	public Optional<PaymentTransaction> findByIdempotencyKey(String idempotencyKey) {
		return jdbcTemplate.query(
				"""
				SELECT transaction_id, idempotency_key, amount, currency, merchant_id, card_token,
				       status, authorization_code, capture_id, refund_id,
				       capture_idempotency_key, refund_idempotency_key, failure_reason
				FROM payment_transaction
				WHERE idempotency_key = ?
				""",
				this::mapTransaction,
				idempotencyKey).stream().findFirst();
	}

	@Override
	public PaymentTransaction save(PaymentTransaction transaction) {
		jdbcTemplate.update(
				"""
				INSERT INTO payment_transaction (
				    idempotency_key, transaction_id, amount, currency, merchant_id, card_token,
				    status, authorization_code, capture_id, refund_id,
				    capture_idempotency_key, refund_idempotency_key, failure_reason)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				ON CONFLICT (idempotency_key) DO UPDATE SET
				    status = EXCLUDED.status,
				    authorization_code = EXCLUDED.authorization_code,
				    capture_id = EXCLUDED.capture_id,
				    refund_id = EXCLUDED.refund_id,
				    capture_idempotency_key = EXCLUDED.capture_idempotency_key,
				    refund_idempotency_key = EXCLUDED.refund_idempotency_key,
				    failure_reason = EXCLUDED.failure_reason
				""",
				transaction.getIdempotencyKey(),
				transaction.getId(),
				transaction.getAmount(),
				transaction.getCurrency(),
				transaction.getMerchantId(),
				transaction.getCardToken(),
				transaction.getStatus().name(),
				transaction.getAuthorizationCode(),
				transaction.getCaptureId(),
				transaction.getRefundId(),
				transaction.getCaptureIdempotencyKey(),
				transaction.getRefundIdempotencyKey(),
				transaction.getFailureReason());
		return transaction;
	}

	@Override
	public void clear() {
		jdbcTemplate.update("DELETE FROM payment_transaction");
	}

	private PaymentTransaction mapTransaction(ResultSet rs, int rowNum) throws SQLException {
		return PaymentTransaction.restore(
				rs.getString("transaction_id"),
				rs.getString("idempotency_key"),
				rs.getBigDecimal("amount"),
				rs.getString("currency"),
				rs.getString("merchant_id"),
				rs.getString("card_token"),
				PaymentStatus.valueOf(rs.getString("status")),
				rs.getString("authorization_code"),
				rs.getString("capture_id"),
				rs.getString("refund_id"),
				rs.getString("capture_idempotency_key"),
				rs.getString("refund_idempotency_key"),
				rs.getString("failure_reason"));
	}
}
