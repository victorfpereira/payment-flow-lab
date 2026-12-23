package br.com.eurekacode.paymentgateway;

import br.com.eurekacode.paymentflow.gateway.GatewayAuthorizationResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class SimulatedGatewayLedger {

	private final ConcurrentHashMap<String, GatewayCall> calls = new ConcurrentHashMap<>();
	private final AtomicInteger authorizationCount = new AtomicInteger();
	private final AtomicInteger captureCount = new AtomicInteger();
	private final AtomicInteger refundCount = new AtomicInteger();
	private final JdbcTemplate jdbcTemplate;

	public SimulatedGatewayLedger(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	public GatewayCall callFor(String idempotencyKey) {
		return calls.computeIfAbsent(idempotencyKey, this::loadOrCreate);
	}

	public void save(String idempotencyKey) {
		GatewayCall call = calls.get(idempotencyKey);
		if (call == null || !call.completed()) {
			return;
		}
		GatewayAuthorizationResponse response = call.response();
		jdbcTemplate.update(
				"""
				INSERT INTO gateway_ledger (
				    authorization_key, card_token, completed, approved, authorization_code, decline_reason,
				    authorization_count, captured, refunded, capture_id, refund_id,
				    capture_count, refund_count, capture_idempotency_key, refund_idempotency_key)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				ON CONFLICT (authorization_key) DO UPDATE SET
				    card_token = EXCLUDED.card_token,
				    completed = EXCLUDED.completed,
				    approved = EXCLUDED.approved,
				    authorization_code = EXCLUDED.authorization_code,
				    decline_reason = EXCLUDED.decline_reason,
				    authorization_count = EXCLUDED.authorization_count,
				    captured = EXCLUDED.captured,
				    refunded = EXCLUDED.refunded,
				    capture_id = EXCLUDED.capture_id,
				    refund_id = EXCLUDED.refund_id,
				    capture_count = EXCLUDED.capture_count,
				    refund_count = EXCLUDED.refund_count,
				    capture_idempotency_key = EXCLUDED.capture_idempotency_key,
				    refund_idempotency_key = EXCLUDED.refund_idempotency_key
				""",
				idempotencyKey,
				call.cardToken(),
				call.completed(),
				response.approved(),
				response.authorizationCode(),
				response.declineReason(),
				call.authorizationCount(),
				call.captured(),
				call.refunded(),
				call.captureId(),
				call.refundId(),
				call.captureCount(),
				call.refundCount(),
				call.captureIdempotencyKey(),
				call.refundIdempotencyKey());
	}

	public int incrementAuthorizations() {
		return authorizationCount.incrementAndGet();
	}

	public int incrementCaptures() {
		return captureCount.incrementAndGet();
	}

	public int incrementRefunds() {
		return refundCount.incrementAndGet();
	}

	public int authorizationCount() {
		return authorizationCount.get();
	}

	public int authorizationCount(String idempotencyKey) {
		GatewayCall call = calls.get(idempotencyKey);
		if (call != null) {
			return call.authorizationCount();
		}
		Integer stored = jdbcTemplate.query(
				"SELECT authorization_count FROM gateway_ledger WHERE authorization_key = ?",
				rs -> rs.next() ? rs.getInt(1) : 0,
				idempotencyKey);
		return stored == null ? 0 : stored;
	}

	public int captureCount(String authorizationKey) {
		GatewayCall call = calls.get(authorizationKey);
		if (call != null) {
			return call.captureCount();
		}
		Integer stored = jdbcTemplate.query(
				"SELECT capture_count FROM gateway_ledger WHERE authorization_key = ?",
				rs -> rs.next() ? rs.getInt(1) : 0,
				authorizationKey);
		return stored == null ? 0 : stored;
	}

	public int refundCount(String authorizationKey) {
		GatewayCall call = calls.get(authorizationKey);
		if (call != null) {
			return call.refundCount();
		}
		Integer stored = jdbcTemplate.query(
				"SELECT refund_count FROM gateway_ledger WHERE authorization_key = ?",
				rs -> rs.next() ? rs.getInt(1) : 0,
				authorizationKey);
		return stored == null ? 0 : stored;
	}

	public void clear() {
		calls.clear();
		authorizationCount.set(0);
		captureCount.set(0);
		refundCount.set(0);
		jdbcTemplate.update("DELETE FROM gateway_ledger");
	}

	private GatewayCall loadOrCreate(String idempotencyKey) {
		return jdbcTemplate.query(
				"""
				SELECT card_token, completed, approved, authorization_code, decline_reason,
				       authorization_count, captured, refunded, capture_id, refund_id,
				       capture_count, refund_count, capture_idempotency_key, refund_idempotency_key
				FROM gateway_ledger
				WHERE authorization_key = ?
				""",
				this::mapCall,
				idempotencyKey).stream().findFirst().orElseGet(GatewayCall::new);
	}

	private GatewayCall mapCall(ResultSet rs, int rowNum) throws SQLException {
		GatewayAuthorizationResponse response = null;
		if (rs.getBoolean("completed")) {
			response = new GatewayAuthorizationResponse(
					rs.getString("authorization_code"),
					rs.getBoolean("approved"),
					rs.getString("decline_reason"));
		}
		return GatewayCall.restore(
				response,
				rs.getString("card_token"),
				rs.getInt("authorization_count"),
				rs.getBoolean("captured"),
				rs.getBoolean("refunded"),
				rs.getString("capture_id"),
				rs.getString("refund_id"),
				rs.getInt("capture_count"),
				rs.getInt("refund_count"),
				rs.getString("capture_idempotency_key"),
				rs.getString("refund_idempotency_key"));
	}

	public static final class GatewayCall {

		private GatewayAuthorizationResponse response;
		private String cardToken;
		private int authorizations;
		private boolean captured;
		private boolean refunded;
		private String captureId;
		private String refundId;
		private int captures;
		private int refunds;
		private String captureIdempotencyKey;
		private String refundIdempotencyKey;

		public static GatewayCall restore(
				GatewayAuthorizationResponse response,
				String cardToken,
				int authorizations,
				boolean captured,
				boolean refunded,
				String captureId,
				String refundId,
				int captures,
				int refunds,
				String captureIdempotencyKey,
				String refundIdempotencyKey) {
			GatewayCall call = new GatewayCall();
			call.response = response;
			call.cardToken = cardToken;
			call.authorizations = authorizations;
			call.captured = captured;
			call.refunded = refunded;
			call.captureId = captureId;
			call.refundId = refundId;
			call.captures = captures;
			call.refunds = refunds;
			call.captureIdempotencyKey = captureIdempotencyKey;
			call.refundIdempotencyKey = refundIdempotencyKey;
			return call;
		}

		public GatewayAuthorizationResponse response() {
			return response;
		}

		public String cardToken() {
			return cardToken;
		}

		public boolean completed() {
			return response != null;
		}

		public int authorizationCount() {
			return authorizations;
		}

		public boolean captured() {
			return captured;
		}

		public boolean refunded() {
			return refunded;
		}

		public String captureId() {
			return captureId;
		}

		public String refundId() {
			return refundId;
		}

		public int captureCount() {
			return captures;
		}

		public int refundCount() {
			return refunds;
		}

		public String captureIdempotencyKey() {
			return captureIdempotencyKey;
		}

		public String refundIdempotencyKey() {
			return refundIdempotencyKey;
		}

		public void complete(GatewayAuthorizationResponse response, boolean authorized, String cardToken) {
			this.response = response;
			this.cardToken = cardToken;
			if (authorized) {
				this.authorizations++;
			}
		}

		public void capture(String captureId, String captureIdempotencyKey) {
			this.captured = true;
			this.captureId = captureId;
			this.captureIdempotencyKey = captureIdempotencyKey;
			this.captures++;
		}

		public void refund(String refundId, String refundIdempotencyKey) {
			this.refunded = true;
			this.refundId = refundId;
			this.refundIdempotencyKey = refundIdempotencyKey;
			this.refunds++;
		}
	}
}
