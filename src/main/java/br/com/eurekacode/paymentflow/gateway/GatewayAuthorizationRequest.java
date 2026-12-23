package br.com.eurekacode.paymentflow.gateway;

import java.math.BigDecimal;

public record GatewayAuthorizationRequest(
		String transactionId,
		BigDecimal amount,
		String currency,
		String merchantId,
		String cardToken) {
}
