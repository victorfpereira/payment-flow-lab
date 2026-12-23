package br.com.eurekacode.paymentflow.api;

public class IdempotencyConflictException extends RuntimeException {

	public IdempotencyConflictException(String idempotencyKey) {
		super("Idempotency-Key already used with a different payload: " + idempotencyKey);
	}
}
