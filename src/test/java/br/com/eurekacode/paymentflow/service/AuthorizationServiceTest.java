package br.com.eurekacode.paymentflow.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.com.eurekacode.paymentflow.api.AuthorizationRequest;
import br.com.eurekacode.paymentflow.api.IdempotencyConflictException;
import br.com.eurekacode.paymentflow.config.CircuitBreakerProperties;
import br.com.eurekacode.paymentflow.domain.FailureReason;
import br.com.eurekacode.paymentflow.domain.InMemoryPaymentTransactionStore;
import br.com.eurekacode.paymentflow.domain.PaymentStateMachine;
import br.com.eurekacode.paymentflow.domain.PaymentStatus;
import br.com.eurekacode.paymentflow.gateway.GatewayAuthorizationResponse;
import br.com.eurekacode.paymentflow.gateway.GatewayCircuitBreaker;
import br.com.eurekacode.paymentflow.gateway.GatewayDeclinedException;
import br.com.eurekacode.paymentflow.gateway.GatewayTimeoutException;
import br.com.eurekacode.paymentflow.gateway.PaymentGatewayClient;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AuthorizationServiceTest {

	@Mock
	private PaymentGatewayClient gatewayClient;

	private AuthorizationService authorizationService;

	@BeforeEach
	void setUp() {
		authorizationService = new AuthorizationService(
				new InMemoryPaymentTransactionStore(),
				gatewayClient,
				new PaymentLockRegistry(),
				new GatewayCircuitBreaker(new CircuitBreakerProperties(3, Duration.ofSeconds(5))),
				new PaymentStateMachine());
	}

	@Test
	void authorizesAndStoresGatewayCode() {
		when(gatewayClient.authorize(eq("key-1"), any()))
				.thenReturn(new GatewayAuthorizationResponse("AUTH-1", true, null));

		AuthorizationResult result = authorizationService.authorize("key-1", request("tok_visa"));

		assertThat(result.replayed()).isFalse();
		assertThat(result.body().status()).isEqualTo(PaymentStatus.AUTHORIZED);
		assertThat(result.body().authorizationCode()).isEqualTo("AUTH-1");
	}

	@Test
	void replayDoesNotCallGatewayAgain() {
		when(gatewayClient.authorize(eq("key-2"), any()))
				.thenReturn(new GatewayAuthorizationResponse("AUTH-2", true, null));

		authorizationService.authorize("key-2", request("tok_visa"));
		AuthorizationResult replay = authorizationService.authorize("key-2", request("tok_visa"));

		assertThat(replay.replayed()).isTrue();
		verify(gatewayClient, times(1)).authorize(eq("key-2"), any());
	}

	@Test
	void timeoutLeavesPending() {
		when(gatewayClient.authorize(eq("key-3"), any()))
				.thenThrow(new GatewayTimeoutException("timed out", null));

		AuthorizationResult result = authorizationService.authorize("key-3", request("tok_slow"));

		assertThat(result.body().status()).isEqualTo(PaymentStatus.PENDING);
		assertThat(result.body().failureReason()).isEqualTo(FailureReason.GATEWAY_TIMEOUT);
	}

	@Test
	void retryAfterTimeoutCallsGatewayAgain() {
		when(gatewayClient.authorize(eq("key-6"), any()))
				.thenThrow(new GatewayTimeoutException("timed out", null))
				.thenReturn(new GatewayAuthorizationResponse("AUTH-6", true, null));

		AuthorizationResult timeout = authorizationService.authorize("key-6", request("tok_slow"));
		AuthorizationResult retry = authorizationService.authorize("key-6", request("tok_slow"));

		assertThat(timeout.body().status()).isEqualTo(PaymentStatus.PENDING);
		assertThat(retry.body().status()).isEqualTo(PaymentStatus.AUTHORIZED);
		assertThat(retry.body().authorizationCode()).isEqualTo("AUTH-6");
		verify(gatewayClient, times(2)).authorize(eq("key-6"), any());
	}

	@Test
	void declinedMarksFailed() {
		when(gatewayClient.authorize(eq("key-4"), any()))
				.thenThrow(new GatewayDeclinedException("declined"));

		AuthorizationResult result = authorizationService.authorize("key-4", request("tok_fail"));

		assertThat(result.body().status()).isEqualTo(PaymentStatus.FAILED);
		assertThat(result.body().failureReason()).isEqualTo(FailureReason.GATEWAY_DECLINED);
	}

	@Test
	void sameKeyWithDifferentPayloadConflicts() {
		when(gatewayClient.authorize(eq("key-5"), any()))
				.thenReturn(new GatewayAuthorizationResponse("AUTH-5", true, null));

		authorizationService.authorize("key-5", request("tok_visa"));

		assertThatThrownBy(() -> authorizationService.authorize("key-5", request("tok_other")))
				.isInstanceOf(IdempotencyConflictException.class);
	}

	private AuthorizationRequest request(String cardToken) {
		return new AuthorizationRequest(new BigDecimal("10.00"), "BRL", "loja-1", cardToken);
	}
}
