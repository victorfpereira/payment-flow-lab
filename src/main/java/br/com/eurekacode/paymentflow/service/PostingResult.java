package br.com.eurekacode.paymentflow.service;

import br.com.eurekacode.paymentflow.api.PaymentResponse;
import br.com.eurekacode.paymentflow.domain.FailureReason;
import br.com.eurekacode.paymentflow.domain.PaymentStatus;
import org.springframework.http.HttpStatus;

public record PostingResult(PaymentResponse body, boolean replayed) {

	public static PostingResult created(PaymentResponse body) {
		return new PostingResult(body, false);
	}

	public static PostingResult replayed(PaymentResponse body) {
		return new PostingResult(body, true);
	}

	public HttpStatus httpStatus() {
		if (replayed) {
			return HttpStatus.OK;
		}
		if (body.status() == PaymentStatus.CAPTURED || body.status() == PaymentStatus.REFUNDED) {
			return HttpStatus.OK;
		}
		if (FailureReason.CAPTURE_TIMEOUT.equals(body.failureReason())
				|| FailureReason.REFUND_TIMEOUT.equals(body.failureReason())) {
			return HttpStatus.GATEWAY_TIMEOUT;
		}
		if (FailureReason.GATEWAY_CIRCUIT_OPEN.equals(body.failureReason())) {
			return HttpStatus.SERVICE_UNAVAILABLE;
		}
		if (FailureReason.GATEWAY_ERROR.equals(body.failureReason())) {
			return HttpStatus.BAD_GATEWAY;
		}
		return HttpStatus.OK;
	}
}
