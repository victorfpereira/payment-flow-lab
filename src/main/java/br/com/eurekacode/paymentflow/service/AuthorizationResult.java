package br.com.eurekacode.paymentflow.service;

import br.com.eurekacode.paymentflow.api.AuthorizationResponse;
import br.com.eurekacode.paymentflow.domain.FailureReason;
import br.com.eurekacode.paymentflow.domain.PaymentStatus;
import org.springframework.http.HttpStatus;

public record AuthorizationResult(AuthorizationResponse body, boolean replayed) {

	public static AuthorizationResult created(AuthorizationResponse body) {
		return new AuthorizationResult(body, false);
	}

	public static AuthorizationResult replayed(AuthorizationResponse body) {
		return new AuthorizationResult(body, true);
	}

	public HttpStatus httpStatus() {
		if (replayed) {
			return HttpStatus.OK;
		}
		if (body.status() == PaymentStatus.AUTHORIZED) {
			return HttpStatus.CREATED;
		}
		if (FailureReason.GATEWAY_TIMEOUT.equals(body.failureReason())) {
			return HttpStatus.GATEWAY_TIMEOUT;
		}
		if (FailureReason.GATEWAY_CIRCUIT_OPEN.equals(body.failureReason())) {
			return HttpStatus.SERVICE_UNAVAILABLE;
		}
		if (FailureReason.GATEWAY_ERROR.equals(body.failureReason())) {
			return HttpStatus.BAD_GATEWAY;
		}
		return HttpStatus.UNPROCESSABLE_CONTENT;
	}
}
