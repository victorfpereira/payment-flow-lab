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
	private String captureId;
	private String refundId;
	private String captureIdempotencyKey;
	private String refundIdempotencyKey;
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

	public static PaymentTransaction restore(
			String id,
			String idempotencyKey,
			BigDecimal amount,
			String currency,
			String merchantId,
			String cardToken,
			PaymentStatus status,
			String authorizationCode,
			String captureId,
			String refundId,
			String captureIdempotencyKey,
			String refundIdempotencyKey,
			String failureReason) {
		PaymentTransaction transaction = new PaymentTransaction(
				id,
				idempotencyKey,
				amount,
				currency,
				merchantId,
				cardToken);
		transaction.status = status;
		transaction.authorizationCode = authorizationCode;
		transaction.captureId = captureId;
		transaction.refundId = refundId;
		transaction.captureIdempotencyKey = captureIdempotencyKey;
		transaction.refundIdempotencyKey = refundIdempotencyKey;
		transaction.failureReason = failureReason;
		return transaction;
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

	public void markAuthorizationUnknown(String reason) {
		this.status = PaymentStatus.PENDING;
		this.authorizationCode = null;
		this.failureReason = reason;
	}

	public void beginCapture(String captureIdempotencyKey) {
		this.captureIdempotencyKey = captureIdempotencyKey;
		this.status = PaymentStatus.CAPTURE_PENDING;
		this.failureReason = null;
	}

	public void markCaptured(String captureId) {
		this.captureId = captureId;
		this.status = PaymentStatus.CAPTURED;
		this.failureReason = null;
	}

	public void markCaptureUnknown(String reason) {
		this.status = PaymentStatus.CAPTURE_PENDING;
		this.failureReason = reason;
	}

	public void abortCapture(String reason) {
		this.status = PaymentStatus.AUTHORIZED;
		this.failureReason = reason;
	}

	public void beginRefund(String refundIdempotencyKey) {
		this.refundIdempotencyKey = refundIdempotencyKey;
		this.status = PaymentStatus.REFUND_PENDING;
		this.failureReason = null;
	}

	public void markRefunded(String refundId) {
		this.refundId = refundId;
		this.status = PaymentStatus.REFUNDED;
		this.failureReason = null;
	}

	public void markRefundUnknown(String reason) {
		this.status = PaymentStatus.REFUND_PENDING;
		this.failureReason = reason;
	}

	public void abortRefund(String reason) {
		this.status = PaymentStatus.CAPTURED;
		this.failureReason = reason;
	}

	public void alignAuthorized(String authorizationCode) {
		this.status = PaymentStatus.AUTHORIZED;
		this.authorizationCode = authorizationCode;
		this.failureReason = null;
	}

	public boolean isCompleted() {
		return status != PaymentStatus.PENDING;
	}

	public boolean canCapture() {
		return status == PaymentStatus.AUTHORIZED || status == PaymentStatus.CAPTURE_PENDING;
	}

	public boolean canRefund() {
		return status == PaymentStatus.CAPTURED || status == PaymentStatus.REFUND_PENDING;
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

	public String getCaptureId() {
		return captureId;
	}

	public String getRefundId() {
		return refundId;
	}

	public String getCaptureIdempotencyKey() {
		return captureIdempotencyKey;
	}

	public String getRefundIdempotencyKey() {
		return refundIdempotencyKey;
	}

	public String getFailureReason() {
		return failureReason;
	}
}
