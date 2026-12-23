package br.com.eurekacode.paymentflow.gateway;

import java.math.BigDecimal;

public record GatewayRefundRequest(
		String authorizationKey,
		String transactionId,
		String captureId,
		BigDecimal amount) {
}
