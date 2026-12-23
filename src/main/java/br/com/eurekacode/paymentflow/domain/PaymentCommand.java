package br.com.eurekacode.paymentflow.domain;

import br.com.eurekacode.paymentflow.api.AuthorizationRequest;

public record PaymentCommand(
		String commandId,
		CommandType type,
		CommandSource source,
		String paymentKey,
		String operationKey,
		AuthorizationRequest authorizationRequest) {

	public static PaymentCommand authorize(
			CommandSource source,
			String paymentKey,
			AuthorizationRequest request) {
		return new PaymentCommand(
				"AUTHORIZE:" + paymentKey,
				CommandType.AUTHORIZE,
				source,
				paymentKey,
				paymentKey,
				request);
	}

	public static PaymentCommand capture(CommandSource source, String paymentKey, String captureKey) {
		return new PaymentCommand(
				"CAPTURE:" + paymentKey + ":" + captureKey,
				CommandType.CAPTURE,
				source,
				paymentKey,
				captureKey,
				null);
	}

	public static PaymentCommand refund(CommandSource source, String paymentKey, String refundKey) {
		return new PaymentCommand(
				"REFUND:" + paymentKey + ":" + refundKey,
				CommandType.REFUND,
				source,
				paymentKey,
				refundKey,
				null);
	}

	public static PaymentCommand recover(CommandSource source, String paymentKey) {
		return new PaymentCommand(
				"RECOVER:" + paymentKey,
				CommandType.RECOVER,
				source,
				paymentKey,
				paymentKey,
				null);
	}
}
