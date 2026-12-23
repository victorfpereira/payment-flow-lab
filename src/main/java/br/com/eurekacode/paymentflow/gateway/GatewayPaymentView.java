package br.com.eurekacode.paymentflow.gateway;

public record GatewayPaymentView(
		String authorizationKey,
		boolean authorized,
		boolean captured,
		boolean refunded,
		String authorizationCode,
		String captureId,
		String refundId) {
}
