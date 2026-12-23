package br.com.eurekacode.paymentflow.gateway;

public class GatewayCircuitOpenException extends RuntimeException {

	public GatewayCircuitOpenException() {
		super("Gateway circuit is open");
	}
}
