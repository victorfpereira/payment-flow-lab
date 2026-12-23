package br.com.eurekacode.paymentflow.api;

import br.com.eurekacode.paymentflow.domain.CommandSource;
import br.com.eurekacode.paymentflow.domain.PaymentCommand;
import br.com.eurekacode.paymentflow.service.AuthorizationResult;
import br.com.eurekacode.paymentflow.service.PaymentCommandProcessor;
import br.com.eurekacode.paymentflow.service.PostingResult;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/payments/queue")
public class PaymentQueueController {

	private final PaymentCommandProcessor commandProcessor;

	public PaymentQueueController(PaymentCommandProcessor commandProcessor) {
		this.commandProcessor = commandProcessor;
	}

	@PostMapping("/authorizations")
	public ResponseEntity<AuthorizationResponse> authorize(
			@RequestHeader(value = AuthorizationController.IDEMPOTENCY_HEADER, required = false) String idempotencyKey,
			@Valid @RequestBody AuthorizationRequest request) {
		String key = requireIdempotencyKey(idempotencyKey);
		AuthorizationResult result = (AuthorizationResult) commandProcessor.acceptFromQueue(
				PaymentCommand.authorize(CommandSource.QUEUE, key, request));
		return ResponseEntity.status(result.httpStatus())
				.header(AuthorizationController.IDEMPOTENCY_HEADER, key)
				.body(result.body());
	}

	@PostMapping("/{paymentKey}/captures")
	public ResponseEntity<PaymentResponse> capture(
			@PathVariable String paymentKey,
			@RequestHeader(value = AuthorizationController.IDEMPOTENCY_HEADER, required = false) String captureKey) {
		String key = requireIdempotencyKey(captureKey);
		PostingResult result = (PostingResult) commandProcessor.acceptFromQueue(
				PaymentCommand.capture(CommandSource.QUEUE, paymentKey, key));
		return ResponseEntity.status(result.httpStatus())
				.header(AuthorizationController.IDEMPOTENCY_HEADER, key)
				.body(result.body());
	}

	@PostMapping("/{paymentKey}/refunds")
	public ResponseEntity<PaymentResponse> refund(
			@PathVariable String paymentKey,
			@RequestHeader(value = AuthorizationController.IDEMPOTENCY_HEADER, required = false) String refundKey) {
		String key = requireIdempotencyKey(refundKey);
		PostingResult result = (PostingResult) commandProcessor.acceptFromQueue(
				PaymentCommand.refund(CommandSource.QUEUE, paymentKey, key));
		return ResponseEntity.status(result.httpStatus())
				.header(AuthorizationController.IDEMPOTENCY_HEADER, key)
				.body(result.body());
	}

	@PostMapping("/{paymentKey}/recover")
	public PaymentResponse recover(@PathVariable String paymentKey) {
		return (PaymentResponse) commandProcessor.acceptFromQueue(
				PaymentCommand.recover(CommandSource.QUEUE, paymentKey));
	}

	private String requireIdempotencyKey(String idempotencyKey) {
		if (idempotencyKey == null || idempotencyKey.isBlank()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key header is required");
		}
		return idempotencyKey.trim();
	}
}
