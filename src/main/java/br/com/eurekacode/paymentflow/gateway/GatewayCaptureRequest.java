package br.com.eurekacode.paymentflow.gateway;

import java.math.BigDecimal;

public record GatewayCaptureRequest(
		String authorizationKey,
		String transactionId,
		String authorizationCode,
		BigDecimal amount) {
}
