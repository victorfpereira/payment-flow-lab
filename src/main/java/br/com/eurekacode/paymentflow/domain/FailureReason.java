package br.com.eurekacode.paymentflow.domain;

public final class FailureReason {

	public static final String GATEWAY_DECLINED = "GATEWAY_DECLINED";
	public static final String GATEWAY_TIMEOUT = "GATEWAY_TIMEOUT";
	public static final String GATEWAY_ERROR = "GATEWAY_ERROR";
	public static final String CAPTURE_TIMEOUT = "CAPTURE_TIMEOUT";
	public static final String REFUND_TIMEOUT = "REFUND_TIMEOUT";
	public static final String GATEWAY_CIRCUIT_OPEN = "GATEWAY_CIRCUIT_OPEN";

	private FailureReason() {
	}
}
