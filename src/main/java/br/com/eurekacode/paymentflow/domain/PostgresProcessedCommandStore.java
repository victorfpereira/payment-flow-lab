package br.com.eurekacode.paymentflow.domain;

import br.com.eurekacode.paymentflow.api.AuthorizationResponse;
import br.com.eurekacode.paymentflow.api.PaymentResponse;
import br.com.eurekacode.paymentflow.service.AuthorizationResult;
import br.com.eurekacode.paymentflow.service.PostingResult;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PostgresProcessedCommandStore implements ProcessedCommandStore {

	private static final String KIND_AUTHORIZATION = "AUTHORIZATION";
	private static final String KIND_POSTING = "POSTING";
	private static final String KIND_PAYMENT = "PAYMENT";

	private final JdbcTemplate jdbcTemplate;

	public PostgresProcessedCommandStore(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	@Override
	public Optional<Object> find(String commandId) {
		return jdbcTemplate.query(
				"""
				SELECT result_kind, transaction_id, payment_key, status, authorization_code,
				       capture_id, refund_id, failure_reason, amount, currency, merchant_id
				FROM processed_command
				WHERE command_id = ?
				""",
				this::mapResult,
				commandId).stream().findFirst();
	}

	@Override
	public void save(String commandId, Object result) {
		StoredResult stored = toStoredResult(result);
		jdbcTemplate.update(
				"""
				INSERT INTO processed_command (
				    command_id, result_kind, transaction_id, payment_key, status,
				    authorization_code, capture_id, refund_id, failure_reason,
				    amount, currency, merchant_id)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				ON CONFLICT (command_id) DO UPDATE SET
				    result_kind = EXCLUDED.result_kind,
				    transaction_id = EXCLUDED.transaction_id,
				    payment_key = EXCLUDED.payment_key,
				    status = EXCLUDED.status,
				    authorization_code = EXCLUDED.authorization_code,
				    capture_id = EXCLUDED.capture_id,
				    refund_id = EXCLUDED.refund_id,
				    failure_reason = EXCLUDED.failure_reason,
				    amount = EXCLUDED.amount,
				    currency = EXCLUDED.currency,
				    merchant_id = EXCLUDED.merchant_id
				""",
				commandId,
				stored.kind(),
				stored.transactionId(),
				stored.paymentKey(),
				stored.status().name(),
				stored.authorizationCode(),
				stored.captureId(),
				stored.refundId(),
				stored.failureReason(),
				stored.amount(),
				stored.currency(),
				stored.merchantId());
	}

	@Override
	public void clear() {
		jdbcTemplate.update("DELETE FROM processed_command");
	}

	private Object mapResult(ResultSet rs, int rowNum) throws SQLException {
		String kind = rs.getString("result_kind");
		PaymentStatus status = PaymentStatus.valueOf(rs.getString("status"));
		if (KIND_AUTHORIZATION.equals(kind)) {
			return AuthorizationResult.created(new AuthorizationResponse(
					rs.getString("transaction_id"),
					rs.getString("payment_key"),
					status,
					rs.getString("authorization_code"),
					rs.getString("failure_reason"),
					rs.getBigDecimal("amount"),
					rs.getString("currency"),
					rs.getString("merchant_id")));
		}
		PaymentResponse payment = new PaymentResponse(
				rs.getString("transaction_id"),
				rs.getString("payment_key"),
				status,
				rs.getString("authorization_code"),
				rs.getString("capture_id"),
				rs.getString("refund_id"),
				rs.getString("failure_reason"),
				rs.getBigDecimal("amount"),
				rs.getString("currency"),
				rs.getString("merchant_id"));
		if (KIND_POSTING.equals(kind)) {
			return PostingResult.created(payment);
		}
		return payment;
	}

	private StoredResult toStoredResult(Object result) {
		if (result instanceof AuthorizationResult authorization) {
			AuthorizationResponse body = authorization.body();
			return new StoredResult(
					KIND_AUTHORIZATION,
					body.transactionId(),
					body.idempotencyKey(),
					body.status(),
					body.authorizationCode(),
					null,
					null,
					body.failureReason(),
					body.amount(),
					body.currency(),
					body.merchantId());
		}
		if (result instanceof PostingResult posting) {
			return fromPayment(KIND_POSTING, posting.body());
		}
		if (result instanceof PaymentResponse payment) {
			return fromPayment(KIND_PAYMENT, payment);
		}
		throw new IllegalArgumentException("Unsupported processed command result: " + result);
	}

	private StoredResult fromPayment(String kind, PaymentResponse payment) {
		return new StoredResult(
				kind,
				payment.transactionId(),
				payment.idempotencyKey(),
				payment.status(),
				payment.authorizationCode(),
				payment.captureId(),
				payment.refundId(),
				payment.failureReason(),
				payment.amount(),
				payment.currency(),
				payment.merchantId());
	}

	private record StoredResult(
			String kind,
			String transactionId,
			String paymentKey,
			PaymentStatus status,
			String authorizationCode,
			String captureId,
			String refundId,
			String failureReason,
			BigDecimal amount,
			String currency,
			String merchantId) {
	}
}
