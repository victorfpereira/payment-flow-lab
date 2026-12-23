package br.com.eurekacode.paymentflow.gateway;

public record GatewayCaptureResponse(
		String captureId,
		boolean captured,
		String declineReason) {
}
