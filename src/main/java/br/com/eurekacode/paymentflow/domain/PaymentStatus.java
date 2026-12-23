package br.com.eurekacode.paymentflow.domain;

public enum PaymentStatus {
	PENDING,
	AUTHORIZED,
	CAPTURE_PENDING,
	CAPTURED,
	REFUND_PENDING,
	REFUNDED,
	FAILED
}
