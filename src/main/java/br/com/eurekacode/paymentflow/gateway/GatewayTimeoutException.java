package br.com.eurekacode.paymentflow.gateway;

public class GatewayTimeoutException extends RuntimeException {

	public GatewayTimeoutException(String message, Throwable cause) {
		super(message, cause);
	}
}
