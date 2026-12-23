package br.com.eurekacode.paymentflow.api;

import br.com.eurekacode.paymentflow.domain.PaymentStatus;
import br.com.eurekacode.paymentflow.domain.PaymentTransaction;
import java.math.BigDecimal;

public record AuthorizationResponse(
		String transactionId,
		String idempotencyKey,
		PaymentStatus status,
		String authorizationCode,
		String failureReason,
		BigDecimal amount,
		String currency,
		String merchantId) {

	public static AuthorizationResponse from(PaymentTransaction transaction) {
		return new AuthorizationResponse(
				transaction.getId(),
				transaction.getIdempotencyKey(),
				transaction.getStatus(),
				transaction.getAuthorizationCode(),
				transaction.getFailureReason(),
				transaction.getAmount(),
				transaction.getCurrency(),
				transaction.getMerchantId());
	}
}
