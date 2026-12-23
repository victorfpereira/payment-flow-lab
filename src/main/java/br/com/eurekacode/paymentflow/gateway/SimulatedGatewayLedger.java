package br.com.eurekacode.paymentflow.gateway;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

@Component
public class SimulatedGatewayLedger {

	private final ConcurrentHashMap<String, GatewayCall> calls = new ConcurrentHashMap<>();
	private final AtomicInteger authorizationCount = new AtomicInteger();
	private final AtomicInteger captureCount = new AtomicInteger();
	private final AtomicInteger refundCount = new AtomicInteger();

	public GatewayCall callFor(String idempotencyKey) {
		return calls.computeIfAbsent(idempotencyKey, key -> new GatewayCall());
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
		return call == null ? 0 : call.authorizationCount();
	}

	public int captureCount(String authorizationKey) {
		GatewayCall call = calls.get(authorizationKey);
		return call == null ? 0 : call.captureCount();
	}

	public int refundCount(String authorizationKey) {
		GatewayCall call = calls.get(authorizationKey);
		return call == null ? 0 : call.refundCount();
	}

	public void clear() {
		calls.clear();
		authorizationCount.set(0);
		captureCount.set(0);
		refundCount.set(0);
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
