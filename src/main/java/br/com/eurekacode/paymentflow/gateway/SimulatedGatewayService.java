package br.com.eurekacode.paymentflow.gateway;

import br.com.eurekacode.paymentflow.config.PaymentGatewayProperties;
import br.com.eurekacode.paymentflow.gateway.SimulatedGatewayLedger.GatewayCall;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class SimulatedGatewayService {

	private static final Logger log = LoggerFactory.getLogger(SimulatedGatewayService.class);

	private final SimulatedGatewayLedger ledger;
	private final PaymentGatewayProperties properties;

	public SimulatedGatewayService(SimulatedGatewayLedger ledger, PaymentGatewayProperties properties) {
		this.ledger = ledger;
		this.properties = properties;
	}

	public GatewayAuthorizationResponse authorize(String idempotencyKey, GatewayAuthorizationRequest request) {
		GatewayCall call = ledger.callFor(idempotencyKey);
		synchronized (call) {
			if (call.completed()) {
				log.info("Gateway idempotency hit for key={}", idempotencyKey);
				return call.response();
			}
			simulateLatency(properties.slowToken().equals(request.cardToken()));
			GatewayAuthorizationResponse response = decide(request);
			boolean authorized = response.approved();
			call.complete(response, authorized);
			if (authorized) {
				ledger.incrementAuthorizations();
			}
			log.info(
					"Gateway processed key={} approved={} authorizationCode={}",
					idempotencyKey,
					response.approved(),
					response.authorizationCode());
			return response;
		}
	}

	private void simulateLatency(boolean slow) {
		if (!slow) {
			return;
		}
		try {
			Thread.sleep(properties.slowDelay());
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Gateway simulation interrupted", ex);
		}
	}

	private GatewayAuthorizationResponse decide(GatewayAuthorizationRequest request) {
		if (properties.failToken().equals(request.cardToken())) {
			return new GatewayAuthorizationResponse(null, false, "card_declined");
		}
		return new GatewayAuthorizationResponse("AUTH-" + UUID.randomUUID(), true, null);
	}
}
