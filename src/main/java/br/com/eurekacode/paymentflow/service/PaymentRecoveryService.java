package br.com.eurekacode.paymentflow.service;

import br.com.eurekacode.paymentflow.api.PaymentResponse;
import br.com.eurekacode.paymentflow.domain.PaymentStateMachine;
import br.com.eurekacode.paymentflow.domain.PaymentTransaction;
import br.com.eurekacode.paymentflow.domain.PaymentTransactionStore;
import br.com.eurekacode.paymentflow.gateway.GatewayPaymentView;
import br.com.eurekacode.paymentflow.gateway.PaymentGatewayClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PaymentRecoveryService {

	private static final Logger log = LoggerFactory.getLogger(PaymentRecoveryService.class);

	private final PaymentTransactionStore store;
	private final PaymentGatewayClient gatewayClient;
	private final PaymentLockRegistry locks;
	private final PaymentStateMachine stateMachine;

	public PaymentRecoveryService(
			PaymentTransactionStore store,
			PaymentGatewayClient gatewayClient,
			PaymentLockRegistry locks,
			PaymentStateMachine stateMachine) {
		this.store = store;
		this.gatewayClient = gatewayClient;
		this.locks = locks;
		this.stateMachine = stateMachine;
	}

	public PaymentResponse recover(String paymentKey) {
		synchronized (locks.lockFor(paymentKey)) {
			PaymentTransaction transaction = store.findByIdempotencyKey(paymentKey)
					.orElseThrow(() -> new ResponseStatusException(
							HttpStatus.NOT_FOUND,
							"Payment not found for idempotencyKey=" + paymentKey));
			GatewayPaymentView gatewayView = gatewayClient.find(paymentKey);
			boolean changed = stateMachine.recover(transaction, gatewayView);
			store.save(transaction);
			log.info(
					"Recovered paymentKey={} changed={} localStatus={} gatewayAuthorized={} gatewayCaptured={} gatewayRefunded={}",
					paymentKey,
					changed,
					transaction.getStatus(),
					gatewayView.authorized(),
					gatewayView.captured(),
					gatewayView.refunded());
			return PaymentResponse.from(transaction);
		}
	}
}
