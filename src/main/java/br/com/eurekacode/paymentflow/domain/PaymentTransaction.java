package br.com.eurekacode.paymentflow.domain;

import br.com.eurekacode.paymentflow.api.AuthorizationRequest;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

public class PaymentTransaction {

	private final String id;
	private final String idempotencyKey;
	private final BigDecimal amount;
	private final String currency;
	private final String merchantId;
	private final String cardToken;
	private PaymentStatus status;
	private String authorizationCode;
	private String failureReason;

	public PaymentTransaction(
			String id,
			String idempotencyKey,
			BigDecimal amount,
			String currency,
			String merchantId,
			String cardToken) {
		this.id = id;
		this.idempotencyKey = idempotencyKey;
		this.amount = amount;
		this.currency = currency;
		this.merchantId = merchantId;
		this.cardToken = cardToken;
		this.status = PaymentStatus.PENDING;
	}

	public static PaymentTransaction pending(String idempotencyKey, AuthorizationRequest request) {
		return new PaymentTransaction(
				UUID.randomUUID().toString(),
				idempotencyKey,
				request.amount(),
				request.currency(),
				request.merchantId(),
				request.cardToken());
	}

	public void authorize(String authorizationCode) {
		this.status = PaymentStatus.AUTHORIZED;
		this.authorizationCode = authorizationCode;
		this.failureReason = null;
	}

	public void fail(String reason) {
		this.status = PaymentStatus.FAILED;
		this.authorizationCode = null;
		this.failureReason = reason;
	}

	public boolean isCompleted() {
		return status != PaymentStatus.PENDING;
	}

	public boolean matches(AuthorizationRequest request) {
		return amount.compareTo(request.amount()) == 0
				&& Objects.equals(currency, request.currency())
				&& Objects.equals(merchantId, request.merchantId())
				&& Objects.equals(cardToken, request.cardToken());
	}

	public String getId() {
		return id;
	}

	public String getIdempotencyKey() {
		return idempotencyKey;
	}

	public BigDecimal getAmount() {
		return amount;
	}

	public String getCurrency() {
		return currency;
	}

	public String getMerchantId() {
		return merchantId;
	}

	public String getCardToken() {
		return cardToken;
	}

	public PaymentStatus getStatus() {
		return status;
	}

	public String getAuthorizationCode() {
		return authorizationCode;
	}

	public String getFailureReason() {
		return failureReason;
	}
}
