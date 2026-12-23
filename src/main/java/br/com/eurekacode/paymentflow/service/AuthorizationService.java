package br.com.eurekacode.paymentflow.service;

import br.com.eurekacode.paymentflow.api.AuthorizationRequest;
import br.com.eurekacode.paymentflow.api.AuthorizationResponse;
import br.com.eurekacode.paymentflow.api.IdempotencyConflictException;
import br.com.eurekacode.paymentflow.api.PaymentResponse;
import br.com.eurekacode.paymentflow.domain.FailureReason;
import br.com.eurekacode.paymentflow.domain.PaymentStateMachine;
import br.com.eurekacode.paymentflow.domain.PaymentTransaction;
import br.com.eurekacode.paymentflow.domain.PaymentTransactionStore;
import br.com.eurekacode.paymentflow.gateway.GatewayAuthorizationRequest;
import br.com.eurekacode.paymentflow.gateway.GatewayAuthorizationResponse;
import br.com.eurekacode.paymentflow.gateway.GatewayCircuitBreaker;
import br.com.eurekacode.paymentflow.gateway.GatewayCircuitOpenException;
import br.com.eurekacode.paymentflow.gateway.GatewayCommunicationException;
import br.com.eurekacode.paymentflow.gateway.GatewayDeclinedException;
import br.com.eurekacode.paymentflow.gateway.GatewayTimeoutException;
import br.com.eurekacode.paymentflow.gateway.PaymentGatewayClient;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class AuthorizationService {

	private static final Logger log = LoggerFactory.getLogger(AuthorizationService.class);

	private final PaymentTransactionStore store;
	private final PaymentGatewayClient gatewayClient;
	private final PaymentLockRegistry locks;
	private final GatewayCircuitBreaker circuitBreaker;
	private final PaymentStateMachine stateMachine;

	public AuthorizationService(
			PaymentTransactionStore store,
			PaymentGatewayClient gatewayClient,
			PaymentLockRegistry locks,
			GatewayCircuitBreaker circuitBreaker,
			PaymentStateMachine stateMachine) {
		this.store = store;
		this.gatewayClient = gatewayClient;
		this.locks = locks;
		this.circuitBreaker = circuitBreaker;
		this.stateMachine = stateMachine;
	}

	public AuthorizationResult authorize(String idempotencyKey, AuthorizationRequest request) {
		Object lock = locks.lockFor(idempotencyKey);
		synchronized (lock) {
			Optional<PaymentTransaction> existing = store.findByIdempotencyKey(idempotencyKey);
			if (existing.isPresent() && existing.get().isCompleted()) {
				PaymentTransaction stored = existing.get();
				if (!stored.matches(request)) {
					throw new IdempotencyConflictException(idempotencyKey);
				}
				log.info("Idempotent replay for key={} status={}", idempotencyKey, stored.getStatus());
				return AuthorizationResult.replayed(AuthorizationResponse.from(stored));
			}

			PaymentTransaction transaction = existing.orElseGet(
					() -> store.save(PaymentTransaction.pending(idempotencyKey, request)));
			if (!transaction.matches(request)) {
				throw new IdempotencyConflictException(idempotencyKey);
			}

			completeAuthorization(transaction);
			return AuthorizationResult.created(AuthorizationResponse.from(transaction));
		}
	}

	public Optional<PaymentResponse> findByIdempotencyKey(String idempotencyKey) {
		return store.findByIdempotencyKey(idempotencyKey)
				.map(PaymentResponse::from);
	}

	public void reset() {
		store.clear();
		locks.clear();
		circuitBreaker.reset();
	}

	private void completeAuthorization(PaymentTransaction transaction) {
		try {
			GatewayAuthorizationResponse gatewayResponse = gatewayClient.authorize(
					transaction.getIdempotencyKey(),
					new GatewayAuthorizationRequest(
							transaction.getId(),
							transaction.getAmount(),
							transaction.getCurrency(),
							transaction.getMerchantId(),
							transaction.getCardToken()));
			if (!gatewayResponse.approved()) {
				stateMachine.fail(transaction, FailureReason.GATEWAY_DECLINED);
			}
			else {
				stateMachine.authorize(transaction, gatewayResponse.authorizationCode());
			}
		}
		catch (GatewayDeclinedException ex) {
			stateMachine.fail(transaction, FailureReason.GATEWAY_DECLINED);
		}
		catch (GatewayTimeoutException ex) {
			stateMachine.markAuthorizationUnknown(transaction, FailureReason.GATEWAY_TIMEOUT);
		}
		catch (GatewayCommunicationException ex) {
			stateMachine.markAuthorizationUnknown(transaction, FailureReason.GATEWAY_ERROR);
		}
		catch (GatewayCircuitOpenException ex) {
			stateMachine.markAuthorizationUnknown(transaction, FailureReason.GATEWAY_CIRCUIT_OPEN);
		}
		store.save(transaction);
		log.info(
				"Authorization finished key={} status={} reason={}",
				transaction.getIdempotencyKey(),
				transaction.getStatus(),
				transaction.getFailureReason());
	}
}
