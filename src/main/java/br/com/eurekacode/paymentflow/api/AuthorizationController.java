package br.com.eurekacode.paymentflow.api;

import br.com.eurekacode.paymentflow.service.AuthorizationResult;
import br.com.eurekacode.paymentflow.service.AuthorizationService;
import jakarta.validation.Valid;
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
@RequestMapping("/payments")
public class AuthorizationController {

	public static final String IDEMPOTENCY_HEADER = "Idempotency-Key";

	private final AuthorizationService authorizationService;

	public AuthorizationController(AuthorizationService authorizationService) {
		this.authorizationService = authorizationService;
	}

	@GetMapping("/{idempotencyKey}")
	public AuthorizationResponse find(@PathVariable String idempotencyKey) {
		return authorizationService.findByIdempotencyKey(idempotencyKey)
				.orElseThrow(() -> new ResponseStatusException(
						HttpStatus.NOT_FOUND,
						"Payment not found for idempotencyKey=" + idempotencyKey));
	}

	@PostMapping("/authorizations")
	public ResponseEntity<AuthorizationResponse> authorize(
			@RequestHeader(value = IDEMPOTENCY_HEADER, required = false) String idempotencyKey,
			@Valid @RequestBody AuthorizationRequest request) {
		String key = requireIdempotencyKey(idempotencyKey);
		AuthorizationResult result = authorizationService.authorize(key, request);
		return ResponseEntity.status(result.httpStatus())
				.header(IDEMPOTENCY_HEADER, key)
				.body(result.body());
	}

	private String requireIdempotencyKey(String idempotencyKey) {
		if (idempotencyKey == null || idempotencyKey.isBlank()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key header is required");
		}
		return idempotencyKey.trim();
	}
}
