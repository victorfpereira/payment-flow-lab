package br.com.eurekacode.paymentflow.domain;

public final class FailureReason {

	public static final String GATEWAY_DECLINED = "GATEWAY_DECLINED";
	public static final String GATEWAY_TIMEOUT = "GATEWAY_TIMEOUT";
	public static final String GATEWAY_ERROR = "GATEWAY_ERROR";

	private FailureReason() {
	}
}
