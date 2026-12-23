package br.com.eurekacode.paymentflow.gateway;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

@Component
public class SimulatedGatewayLedger {

	private final ConcurrentHashMap<String, GatewayCall> calls = new ConcurrentHashMap<>();
	private final AtomicInteger authorizationCount = new AtomicInteger();

	public GatewayCall callFor(String idempotencyKey) {
		return calls.computeIfAbsent(idempotencyKey, key -> new GatewayCall());
	}

	public int incrementAuthorizations() {
		return authorizationCount.incrementAndGet();
	}

	public int authorizationCount() {
		return authorizationCount.get();
	}

	public int authorizationCount(String idempotencyKey) {
		GatewayCall call = calls.get(idempotencyKey);
		return call == null ? 0 : call.authorizationCount();
	}

	public void clear() {
		calls.clear();
		authorizationCount.set(0);
	}

	public static final class GatewayCall {

		private GatewayAuthorizationResponse response;
		private int authorizations;

		public GatewayAuthorizationResponse response() {
			return response;
		}

		public boolean completed() {
			return response != null;
		}

		public int authorizationCount() {
			return authorizations;
		}

		public void complete(GatewayAuthorizationResponse response, boolean authorized) {
			this.response = response;
			if (authorized) {
				this.authorizations++;
			}
		}
	}
}
