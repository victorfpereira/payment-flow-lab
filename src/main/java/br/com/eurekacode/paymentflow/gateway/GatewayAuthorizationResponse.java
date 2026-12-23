package br.com.eurekacode.paymentflow.gateway;

public record GatewayAuthorizationResponse(
		String authorizationCode,
		boolean approved,
		String declineReason) {
}
