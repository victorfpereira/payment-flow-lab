package br.com.eurekacode.paymentflow.domain;

import br.com.eurekacode.paymentflow.api.InvalidPaymentStateException;
import br.com.eurekacode.paymentflow.gateway.GatewayPaymentView;
import org.springframework.stereotype.Component;

@Component
public class PaymentStateMachine {

	public void authorize(PaymentTransaction transaction, String authorizationCode) {
		require(transaction, PaymentStatus.PENDING);
		transaction.authorize(authorizationCode);
	}

	public void fail(PaymentTransaction transaction, String reason) {
		require(transaction, PaymentStatus.PENDING);
		transaction.fail(reason);
	}

	public void markAuthorizationUnknown(PaymentTransaction transaction, String reason) {
		require(transaction, PaymentStatus.PENDING);
		transaction.markAuthorizationUnknown(reason);
	}

	public void beginCapture(PaymentTransaction transaction, String captureKey) {
		if (!transaction.canCapture()) {
			throw invalid(transaction, "Capture requires AUTHORIZED or CAPTURE_PENDING");
		}
		transaction.beginCapture(captureKey);
	}

	public void markCaptured(PaymentTransaction transaction, String captureId) {
		if (transaction.getStatus() != PaymentStatus.CAPTURE_PENDING
				&& transaction.getStatus() != PaymentStatus.AUTHORIZED) {
			throw invalid(transaction, "Capture confirmation requires CAPTURE_PENDING or AUTHORIZED");
		}
		transaction.markCaptured(captureId);
	}

	public void markCaptureUnknown(PaymentTransaction transaction, String reason) {
		require(transaction, PaymentStatus.CAPTURE_PENDING);
		transaction.markCaptureUnknown(reason);
	}

	public void abortCapture(PaymentTransaction transaction, String reason) {
		require(transaction, PaymentStatus.CAPTURE_PENDING);
		transaction.abortCapture(reason);
	}

	public void beginRefund(PaymentTransaction transaction, String refundKey) {
		if (!transaction.canRefund()) {
			throw invalid(transaction, "Refund requires CAPTURED or REFUND_PENDING");
		}
		transaction.beginRefund(refundKey);
	}

	public void markRefunded(PaymentTransaction transaction, String refundId) {
		if (transaction.getStatus() != PaymentStatus.REFUND_PENDING
				&& transaction.getStatus() != PaymentStatus.CAPTURED) {
			throw invalid(transaction, "Refund confirmation requires REFUND_PENDING or CAPTURED");
		}
		transaction.markRefunded(refundId);
	}

	public void markRefundUnknown(PaymentTransaction transaction, String reason) {
		require(transaction, PaymentStatus.REFUND_PENDING);
		transaction.markRefundUnknown(reason);
	}

	public void abortRefund(PaymentTransaction transaction, String reason) {
		require(transaction, PaymentStatus.REFUND_PENDING);
		transaction.abortRefund(reason);
	}

	public boolean recover(PaymentTransaction transaction, GatewayPaymentView gatewayView) {
		if (gatewayView.refunded() && canMoveTo(transaction.getStatus(), PaymentStatus.REFUNDED)) {
			transaction.markRefunded(gatewayView.refundId());
			return true;
		}
		if (gatewayView.captured() && canMoveTo(transaction.getStatus(), PaymentStatus.CAPTURED)) {
			transaction.markCaptured(gatewayView.captureId());
			return true;
		}
		if (gatewayView.authorized() && canMoveTo(transaction.getStatus(), PaymentStatus.AUTHORIZED)) {
			transaction.alignAuthorized(gatewayView.authorizationCode());
			return true;
		}
		return false;
	}

	public boolean canMoveTo(PaymentStatus from, PaymentStatus to) {
		if (from == to) {
			return false;
		}
		return switch (to) {
			case AUTHORIZED -> from == PaymentStatus.PENDING || from == PaymentStatus.FAILED;
			case CAPTURED -> from == PaymentStatus.AUTHORIZED
					|| from == PaymentStatus.CAPTURE_PENDING
					|| from == PaymentStatus.PENDING
					|| from == PaymentStatus.FAILED;
			case REFUNDED -> from == PaymentStatus.CAPTURED
					|| from == PaymentStatus.REFUND_PENDING
					|| from == PaymentStatus.CAPTURE_PENDING
					|| from == PaymentStatus.AUTHORIZED
					|| from == PaymentStatus.PENDING
					|| from == PaymentStatus.FAILED;
			default -> false;
		};
	}

	private void require(PaymentTransaction transaction, PaymentStatus expected) {
		if (transaction.getStatus() != expected) {
			throw invalid(transaction, "Expected " + expected);
		}
	}

	private InvalidPaymentStateException invalid(PaymentTransaction transaction, String message) {
		return new InvalidPaymentStateException(message + ", current=" + transaction.getStatus());
	}
}
