package br.com.eurekacode.paymentflow.api;

import br.com.eurekacode.paymentflow.service.AuthorizationResult;
import br.com.eurekacode.paymentflow.service.AuthorizationService;
import br.com.eurekacode.paymentflow.service.PaymentCommandProcessor;
import br.com.eurekacode.paymentflow.service.PaymentPostingService;
import br.com.eurekacode.paymentflow.service.PostingResult;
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
	private final PaymentPostingService paymentPostingService;
	private final PaymentCommandProcessor commandProcessor;

	public AuthorizationController(
			AuthorizationService authorizationService,
			PaymentPostingService paymentPostingService,
			PaymentCommandProcessor commandProcessor) {
		this.authorizationService = authorizationService;
		this.paymentPostingService = paymentPostingService;
		this.commandProcessor = commandProcessor;
	}

	@GetMapping("/{idempotencyKey}")
	public PaymentResponse find(@PathVariable String idempotencyKey) {
		return authorizationService.findByIdempotencyKey(idempotencyKey)
				.orElseThrow(() -> new ResponseStatusException(
						HttpStatus.NOT_FOUND,
						"Payment not found for idempotencyKey=" + idempotencyKey));
	}

	@PostMapping("/{idempotencyKey}/captures")
	public ResponseEntity<PaymentResponse> capture(
			@PathVariable String idempotencyKey,
			@RequestHeader(value = IDEMPOTENCY_HEADER, required = false) String captureKey) {
		PostingResult result = commandProcessor.captureFromApi(idempotencyKey, requireIdempotencyKey(captureKey));
		return ResponseEntity.status(result.httpStatus())
				.header(IDEMPOTENCY_HEADER, captureKey.trim())
				.body(result.body());
	}

	@PostMapping("/{idempotencyKey}/refunds")
	public ResponseEntity<PaymentResponse> refund(
			@PathVariable String idempotencyKey,
			@RequestHeader(value = IDEMPOTENCY_HEADER, required = false) String refundKey) {
		PostingResult result = commandProcessor.refundFromApi(idempotencyKey, requireIdempotencyKey(refundKey));
		return ResponseEntity.status(result.httpStatus())
				.header(IDEMPOTENCY_HEADER, refundKey.trim())
				.body(result.body());
	}

	@PostMapping("/{idempotencyKey}/reconcile")
	public PaymentResponse reconcile(@PathVariable String idempotencyKey) {
		return paymentPostingService.reconcile(idempotencyKey);
	}

	@PostMapping("/{idempotencyKey}/recover")
	public PaymentResponse recover(@PathVariable String idempotencyKey) {
		return commandProcessor.recoverFromApi(idempotencyKey);
	}

	@PostMapping("/authorizations")
	public ResponseEntity<AuthorizationResponse> authorize(
			@RequestHeader(value = IDEMPOTENCY_HEADER, required = false) String idempotencyKey,
			@Valid @RequestBody AuthorizationRequest request) {
		String key = requireIdempotencyKey(idempotencyKey);
		AuthorizationResult result = commandProcessor.authorizeFromApi(key, request);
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
