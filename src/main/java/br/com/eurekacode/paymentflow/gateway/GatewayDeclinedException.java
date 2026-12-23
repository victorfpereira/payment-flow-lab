package br.com.eurekacode.paymentflow.gateway;

public class GatewayDeclinedException extends RuntimeException {

	public GatewayDeclinedException(String message) {
		super(message);
	}
}
