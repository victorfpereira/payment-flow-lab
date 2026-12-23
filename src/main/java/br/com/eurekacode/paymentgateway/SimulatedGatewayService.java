package br.com.eurekacode.paymentgateway;

import br.com.eurekacode.paymentflow.gateway.GatewayAuthorizationRequest;
import br.com.eurekacode.paymentflow.gateway.GatewayAuthorizationResponse;
import br.com.eurekacode.paymentflow.gateway.GatewayCaptureRequest;
import br.com.eurekacode.paymentflow.gateway.GatewayCaptureResponse;
import br.com.eurekacode.paymentflow.gateway.GatewayPaymentView;
import br.com.eurekacode.paymentflow.gateway.GatewayRefundRequest;
import br.com.eurekacode.paymentflow.gateway.GatewayRefundResponse;
import br.com.eurekacode.paymentgateway.SimulatedGatewayLedger.GatewayCall;
import br.com.eurekacode.paymentgateway.config.GatewaySimulatorProperties;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class SimulatedGatewayService {

	private static final Logger log = LoggerFactory.getLogger(SimulatedGatewayService.class);

	private final SimulatedGatewayLedger ledger;
	private final GatewaySimulatorProperties properties;

	public SimulatedGatewayService(SimulatedGatewayLedger ledger, GatewaySimulatorProperties properties) {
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
			rejectIfDown(request.cardToken());
			simulateLatency(properties.slowToken().equals(request.cardToken()), properties.slowDelay());
			GatewayAuthorizationResponse response = decide(request);
			boolean authorized = response.approved();
			call.complete(response, authorized, request.cardToken());
			ledger.save(idempotencyKey);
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

	public GatewayCaptureResponse capture(String captureKey, GatewayCaptureRequest request) {
		GatewayCall call = requireAuthorizedCall(request.authorizationKey());
		synchronized (call) {
			if (call.captured()) {
				log.info("Gateway capture idempotency hit for authorizationKey={}", request.authorizationKey());
				return new GatewayCaptureResponse(call.captureId(), true, null);
			}
			rejectIfDown(call.cardToken());
			simulateLatency(properties.captureSlowToken().equals(call.cardToken()), properties.postSlowDelay());
			String captureId = "CAP-" + UUID.randomUUID();
			call.capture(captureId, captureKey);
			ledger.save(request.authorizationKey());
			ledger.incrementCaptures();
			log.info("Gateway captured authorizationKey={} captureId={}", request.authorizationKey(), captureId);
			return new GatewayCaptureResponse(captureId, true, null);
		}
	}

	public GatewayRefundResponse refund(String refundKey, GatewayRefundRequest request) {
		GatewayCall call = requireAuthorizedCall(request.authorizationKey());
		synchronized (call) {
			if (!call.captured()) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, "Payment is not captured");
			}
			if (call.refunded()) {
				log.info("Gateway refund idempotency hit for authorizationKey={}", request.authorizationKey());
				return new GatewayRefundResponse(call.refundId(), true, null);
			}
			rejectIfDown(call.cardToken());
			simulateLatency(properties.refundSlowToken().equals(call.cardToken()), properties.postSlowDelay());
			String refundId = "REF-" + UUID.randomUUID();
			call.refund(refundId, refundKey);
			ledger.save(request.authorizationKey());
			ledger.incrementRefunds();
			log.info("Gateway refunded authorizationKey={} refundId={}", request.authorizationKey(), refundId);
			return new GatewayRefundResponse(refundId, true, null);
		}
	}

	public GatewayPaymentView find(String authorizationKey) {
		GatewayCall call = ledger.callFor(authorizationKey);
		synchronized (call) {
			boolean authorized = call.completed() && call.response().approved();
			String authorizationCode = authorized ? call.response().authorizationCode() : null;
			return new GatewayPaymentView(
					authorizationKey,
					authorized,
					call.captured(),
					call.refunded(),
					authorizationCode,
					call.captureId(),
					call.refundId());
		}
	}

	private GatewayCall requireAuthorizedCall(String authorizationKey) {
		GatewayCall call = ledger.callFor(authorizationKey);
		synchronized (call) {
			if (!call.completed() || !call.response().approved()) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, "Payment is not authorized");
			}
		}
		return call;
	}

	private void rejectIfDown(String cardToken) {
		if (properties.downToken().equals(cardToken)) {
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Gateway unavailable");
		}
	}

	private void simulateLatency(boolean slow, Duration delay) {
		if (!slow) {
			return;
		}
		try {
			Thread.sleep(delay);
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
