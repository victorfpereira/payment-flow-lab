package br.com.eurekacode.paymentflow.api;

public class InvalidPaymentStateException extends RuntimeException {

	public InvalidPaymentStateException(String message) {
		super(message);
	}
}
