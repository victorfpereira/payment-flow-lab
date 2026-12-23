package br.com.eurekacode.paymentgateway;

import br.com.eurekacode.paymentflow.gateway.GatewayAuthorizationRequest;
import br.com.eurekacode.paymentflow.gateway.GatewayAuthorizationResponse;
import br.com.eurekacode.paymentflow.gateway.GatewayCaptureRequest;
import br.com.eurekacode.paymentflow.gateway.GatewayCaptureResponse;
import br.com.eurekacode.paymentflow.gateway.GatewayHeaders;
import br.com.eurekacode.paymentflow.gateway.GatewayPaymentView;
import br.com.eurekacode.paymentflow.gateway.GatewayRefundRequest;
import br.com.eurekacode.paymentflow.gateway.GatewayRefundResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/internal/gateway")
public class SimulatedGatewayController {

	private final SimulatedGatewayService gatewayService;
	private final SimulatedGatewayLedger gatewayLedger;

	public SimulatedGatewayController(SimulatedGatewayService gatewayService, SimulatedGatewayLedger gatewayLedger) {
		this.gatewayService = gatewayService;
		this.gatewayLedger = gatewayLedger;
	}

	@GetMapping("/payments/{authorizationKey}")
	public GatewayPaymentView find(@PathVariable String authorizationKey) {
		return gatewayService.find(authorizationKey);
	}

	@PostMapping("/authorizations")
	public ResponseEntity<GatewayAuthorizationResponse> authorize(
			@RequestHeader(GatewayHeaders.IDEMPOTENCY_HEADER) String idempotencyKey,
			@RequestBody GatewayAuthorizationRequest request) {
		String key = requireIdempotencyKey(idempotencyKey);
		GatewayAuthorizationResponse response = gatewayService.authorize(key, request);
		if (!response.approved()) {
			return ResponseEntity.unprocessableContent().body(response);
		}
		return ResponseEntity.ok(response);
	}

	@PostMapping("/captures")
	public GatewayCaptureResponse capture(
			@RequestHeader(GatewayHeaders.IDEMPOTENCY_HEADER) String idempotencyKey,
			@RequestBody GatewayCaptureRequest request) {
		return gatewayService.capture(requireIdempotencyKey(idempotencyKey), request);
	}

	@PostMapping("/refunds")
	public GatewayRefundResponse refund(
			@RequestHeader(GatewayHeaders.IDEMPOTENCY_HEADER) String idempotencyKey,
			@RequestBody GatewayRefundRequest request) {
		return gatewayService.refund(requireIdempotencyKey(idempotencyKey), request);
	}

	@PostMapping("/reset")
	public void reset() {
		gatewayLedger.clear();
	}

	private String requireIdempotencyKey(String idempotencyKey) {
		if (idempotencyKey == null || idempotencyKey.isBlank()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key is required");
		}
		return idempotencyKey.trim();
	}
}
