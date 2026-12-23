package br.com.eurekacode.paymentflow.gateway;

public interface PaymentGatewayClient {

	GatewayAuthorizationResponse authorize(String idempotencyKey, GatewayAuthorizationRequest request);
}
