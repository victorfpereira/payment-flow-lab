package br.com.eurekacode.paymentflow.gateway;

public record GatewayRefundResponse(
		String refundId,
		boolean refunded,
		String declineReason) {
}
