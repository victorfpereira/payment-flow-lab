package br.com.eurekacode.paymentflow.gateway;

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

	public static final String IDEMPOTENCY_HEADER = "Idempotency-Key";

	private final SimulatedGatewayService gatewayService;

	public SimulatedGatewayController(SimulatedGatewayService gatewayService) {
		this.gatewayService = gatewayService;
	}

	@GetMapping("/payments/{authorizationKey}")
	public GatewayPaymentView find(@PathVariable String authorizationKey) {
		return gatewayService.find(authorizationKey);
	}

	@PostMapping("/authorizations")
	public ResponseEntity<GatewayAuthorizationResponse> authorize(
			@RequestHeader(IDEMPOTENCY_HEADER) String idempotencyKey,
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
			@RequestHeader(IDEMPOTENCY_HEADER) String idempotencyKey,
			@RequestBody GatewayCaptureRequest request) {
		return gatewayService.capture(requireIdempotencyKey(idempotencyKey), request);
	}

	@PostMapping("/refunds")
	public GatewayRefundResponse refund(
			@RequestHeader(IDEMPOTENCY_HEADER) String idempotencyKey,
			@RequestBody GatewayRefundRequest request) {
		return gatewayService.refund(requireIdempotencyKey(idempotencyKey), request);
	}

	private String requireIdempotencyKey(String idempotencyKey) {
		if (idempotencyKey == null || idempotencyKey.isBlank()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key is required");
		}
		return idempotencyKey.trim();
	}
}
