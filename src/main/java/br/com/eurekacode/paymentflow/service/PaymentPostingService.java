package br.com.eurekacode.paymentflow.service;

import br.com.eurekacode.paymentflow.api.InvalidPaymentStateException;
import br.com.eurekacode.paymentflow.api.PaymentResponse;
import br.com.eurekacode.paymentflow.domain.FailureReason;
import br.com.eurekacode.paymentflow.domain.PaymentStatus;
import br.com.eurekacode.paymentflow.domain.PaymentStateMachine;
import br.com.eurekacode.paymentflow.domain.PaymentTransaction;
import br.com.eurekacode.paymentflow.domain.PaymentTransactionStore;
import br.com.eurekacode.paymentflow.gateway.GatewayCaptureRequest;
import br.com.eurekacode.paymentflow.gateway.GatewayCaptureResponse;
import br.com.eurekacode.paymentflow.gateway.GatewayCircuitOpenException;
import br.com.eurekacode.paymentflow.gateway.GatewayCommunicationException;
import br.com.eurekacode.paymentflow.gateway.GatewayPaymentView;
import br.com.eurekacode.paymentflow.gateway.GatewayRefundRequest;
import br.com.eurekacode.paymentflow.gateway.GatewayRefundResponse;
import br.com.eurekacode.paymentflow.gateway.GatewayTimeoutException;
import br.com.eurekacode.paymentflow.gateway.PaymentGatewayClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PaymentPostingService {

	private static final Logger log = LoggerFactory.getLogger(PaymentPostingService.class);

	private final PaymentTransactionStore store;
	private final PaymentGatewayClient gatewayClient;
	private final PaymentLockRegistry locks;
	private final PaymentStateMachine stateMachine;

	public PaymentPostingService(
			PaymentTransactionStore store,
			PaymentGatewayClient gatewayClient,
			PaymentLockRegistry locks,
			PaymentStateMachine stateMachine) {
		this.store = store;
		this.gatewayClient = gatewayClient;
		this.locks = locks;
		this.stateMachine = stateMachine;
	}

	public PostingResult capture(String paymentKey, String captureKey) {
		synchronized (locks.lockFor(paymentKey)) {
			PaymentTransaction transaction = requirePayment(paymentKey);
			if (transaction.getStatus() == PaymentStatus.CAPTURED
					|| transaction.getStatus() == PaymentStatus.REFUNDED
					|| transaction.getStatus() == PaymentStatus.REFUND_PENDING) {
				log.info("Capture replay for paymentKey={} status={}", paymentKey, transaction.getStatus());
				return PostingResult.replayed(PaymentResponse.from(transaction));
			}
			if (!transaction.canCapture()) {
				throw new InvalidPaymentStateException(
						"Capture requires AUTHORIZED or CAPTURE_PENDING, current=" + transaction.getStatus());
			}

			stateMachine.beginCapture(transaction, captureKey);
			store.save(transaction);
			try {
				GatewayCaptureResponse gatewayResponse = gatewayClient.capture(
						captureKey,
						new GatewayCaptureRequest(
								transaction.getIdempotencyKey(),
								transaction.getId(),
								transaction.getAuthorizationCode(),
								transaction.getAmount()));
				stateMachine.markCaptured(transaction, gatewayResponse.captureId());
			}
			catch (GatewayTimeoutException ex) {
				stateMachine.markCaptureUnknown(transaction, FailureReason.CAPTURE_TIMEOUT);
			}
			catch (GatewayCommunicationException ex) {
				stateMachine.markCaptureUnknown(transaction, FailureReason.GATEWAY_ERROR);
			}
			catch (GatewayCircuitOpenException ex) {
				stateMachine.abortCapture(transaction, FailureReason.GATEWAY_CIRCUIT_OPEN);
			}
			store.save(transaction);
			log.info(
					"Capture finished paymentKey={} status={} reason={}",
					paymentKey,
					transaction.getStatus(),
					transaction.getFailureReason());
			boolean replayed = false;
			return new PostingResult(PaymentResponse.from(transaction), replayed);
		}
	}

	public PostingResult refund(String paymentKey, String refundKey) {
		synchronized (locks.lockFor(paymentKey)) {
			PaymentTransaction transaction = requirePayment(paymentKey);
			if (transaction.getStatus() == PaymentStatus.REFUNDED) {
				log.info("Refund replay for paymentKey={}", paymentKey);
				return PostingResult.replayed(PaymentResponse.from(transaction));
			}
			if (!transaction.canRefund()) {
				throw new InvalidPaymentStateException(
						"Refund requires CAPTURED or REFUND_PENDING, current=" + transaction.getStatus());
			}

			stateMachine.beginRefund(transaction, refundKey);
			store.save(transaction);
			try {
				GatewayRefundResponse gatewayResponse = gatewayClient.refund(
						refundKey,
						new GatewayRefundRequest(
								transaction.getIdempotencyKey(),
								transaction.getId(),
								transaction.getCaptureId(),
								transaction.getAmount()));
				stateMachine.markRefunded(transaction, gatewayResponse.refundId());
			}
			catch (GatewayTimeoutException ex) {
				stateMachine.markRefundUnknown(transaction, FailureReason.REFUND_TIMEOUT);
			}
			catch (GatewayCommunicationException ex) {
				stateMachine.markRefundUnknown(transaction, FailureReason.GATEWAY_ERROR);
			}
			catch (GatewayCircuitOpenException ex) {
				stateMachine.abortRefund(transaction, FailureReason.GATEWAY_CIRCUIT_OPEN);
			}
			store.save(transaction);
			log.info(
					"Refund finished paymentKey={} status={} reason={}",
					paymentKey,
					transaction.getStatus(),
					transaction.getFailureReason());
			return PostingResult.created(PaymentResponse.from(transaction));
		}
	}

	public PaymentResponse reconcile(String paymentKey) {
		synchronized (locks.lockFor(paymentKey)) {
			PaymentTransaction transaction = requirePayment(paymentKey);
			GatewayPaymentView gatewayView = gatewayClient.find(paymentKey);
			align(transaction, gatewayView);
			store.save(transaction);
			log.info(
					"Reconciled paymentKey={} localStatus={} gatewayCaptured={} gatewayRefunded={}",
					paymentKey,
					transaction.getStatus(),
					gatewayView.captured(),
					gatewayView.refunded());
			return PaymentResponse.from(transaction);
		}
	}

	private void align(PaymentTransaction transaction, GatewayPaymentView gatewayView) {
		stateMachine.recover(transaction, gatewayView);
	}

	PaymentTransaction requirePayment(String paymentKey) {
		return store.findByIdempotencyKey(paymentKey)
				.filter(PaymentTransaction::isCompleted)
				.orElseThrow(() -> new ResponseStatusException(
						HttpStatus.NOT_FOUND,
						"Payment not found for idempotencyKey=" + paymentKey));
	}
}
