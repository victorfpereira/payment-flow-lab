package br.com.eurekacode.paymentflow.api;

import br.com.eurekacode.paymentflow.domain.PaymentStatus;
import br.com.eurekacode.paymentflow.domain.PaymentTransaction;
import java.math.BigDecimal;

public record PaymentResponse(
		String transactionId,
		String idempotencyKey,
		PaymentStatus status,
		String authorizationCode,
		String captureId,
		String refundId,
		String failureReason,
		BigDecimal amount,
		String currency,
		String merchantId) {

	public static PaymentResponse from(PaymentTransaction transaction) {
		return new PaymentResponse(
				transaction.getId(),
				transaction.getIdempotencyKey(),
				transaction.getStatus(),
				transaction.getAuthorizationCode(),
				transaction.getCaptureId(),
				transaction.getRefundId(),
				transaction.getFailureReason(),
				transaction.getAmount(),
				transaction.getCurrency(),
				transaction.getMerchantId());
	}
}
