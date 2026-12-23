package br.com.eurekacode.paymentflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import br.com.eurekacode.paymentflow.api.AuthorizationController;
import br.com.eurekacode.paymentflow.api.AuthorizationRequest;
import br.com.eurekacode.paymentflow.api.AuthorizationResponse;
import br.com.eurekacode.paymentflow.api.PaymentResponse;
import br.com.eurekacode.paymentflow.config.CircuitBreakerProperties;
import br.com.eurekacode.paymentflow.domain.FailureReason;
import br.com.eurekacode.paymentflow.domain.PaymentStatus;
import br.com.eurekacode.paymentflow.gateway.CircuitState;
import br.com.eurekacode.paymentflow.gateway.GatewayCircuitBreaker;
import br.com.eurekacode.paymentflow.gateway.SimulatedGatewayLedger;
import br.com.eurekacode.paymentflow.service.AuthorizationService;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PaymentResilienceTest {

	@LocalServerPort
	private int port;

	@Autowired
	private SimulatedGatewayLedger gatewayLedger;

	@Autowired
	private AuthorizationService authorizationService;

	@Autowired
	private GatewayCircuitBreaker circuitBreaker;

	@Autowired
	private CircuitBreakerProperties circuitBreakerProperties;

	private RestClient restClient;

	@BeforeEach
	void resetState() {
		authorizationService.reset();
		gatewayLedger.clear();
		restClient = RestClient.builder()
				.baseUrl("http://127.0.0.1:" + port)
				.build();
	}

	@Test
	void openCircuitFailsFastWithoutAuthorizingOrCapturing() {
		openCircuit();

		long started = System.nanoTime();
		ResponseEntity<AuthorizationResponse> blocked = postAuthorization("pay-open", "tok_visa");
		Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

		assertThat(circuitBreaker.state()).isEqualTo(CircuitState.OPEN);
		assertThat(blocked.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
		assertThat(blocked.getBody()).isNotNull();
		assertThat(blocked.getBody().status()).isEqualTo(PaymentStatus.FAILED);
		assertThat(blocked.getBody().failureReason()).isEqualTo(FailureReason.GATEWAY_CIRCUIT_OPEN);
		assertThat(blocked.getBody().authorizationCode()).isNull();
		assertThat(gatewayLedger.authorizationCount("pay-open")).isZero();
		assertThat(elapsed).isLessThan(Duration.ofMillis(200));

		authorizationService.reset();
		gatewayLedger.clear();
		assertThat(postAuthorization("pay-cap-open", "tok_visa").getStatusCode()).isEqualTo(HttpStatus.CREATED);
		openCircuit();

		ResponseEntity<PaymentResponse> capture = post("/payments/pay-cap-open/captures", "cap-open");
		assertThat(capture.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
		assertThat(capture.getBody()).isNotNull();
		assertThat(capture.getBody().status()).isEqualTo(PaymentStatus.AUTHORIZED);
		assertThat(capture.getBody().failureReason()).isEqualTo(FailureReason.GATEWAY_CIRCUIT_OPEN);
		assertThat(capture.getBody().captureId()).isNull();
		assertThat(gatewayLedger.captureCount("pay-cap-open")).isZero();
	}

	@Test
	void circuitRecoversAfterWaitAndSuccessfulProbe() {
		openCircuit();
		assertThat(circuitBreaker.state()).isEqualTo(CircuitState.OPEN);

		await().atMost(circuitBreakerProperties.waitDuration().plusMillis(400))
				.untilAsserted(() -> assertThat(circuitBreaker.state()).isEqualTo(CircuitState.HALF_OPEN));

		ResponseEntity<AuthorizationResponse> recovered = postAuthorization("pay-recover", "tok_visa");

		assertThat(recovered.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(recovered.getBody()).isNotNull();
		assertThat(recovered.getBody().status()).isEqualTo(PaymentStatus.AUTHORIZED);
		assertThat(circuitBreaker.state()).isEqualTo(CircuitState.CLOSED);
		assertThat(gatewayLedger.authorizationCount("pay-recover")).isEqualTo(1);
	}

	@Test
	void retryAndOpenCircuitStillRespectIdempotency() {
		ResponseEntity<AuthorizationResponse> first = postAuthorization("pay-idem-cb", "tok_visa");
		assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(gatewayLedger.authorizationCount("pay-idem-cb")).isEqualTo(1);

		openCircuit();

		ResponseEntity<AuthorizationResponse> replay = postAuthorization("pay-idem-cb", "tok_visa");
		assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(replay.getBody()).isEqualTo(first.getBody());
		assertThat(gatewayLedger.authorizationCount("pay-idem-cb")).isEqualTo(1);

		ResponseEntity<AuthorizationResponse> other = postAuthorization("pay-idem-other", "tok_visa");
		assertThat(other.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
		assertThat(other.getBody()).isNotNull();
		assertThat(other.getBody().status()).isNotEqualTo(PaymentStatus.AUTHORIZED);
		assertThat(gatewayLedger.authorizationCount("pay-idem-other")).isZero();
		assertThat(gatewayLedger.authorizationCount("pay-idem-cb")).isEqualTo(1);
	}

	private void openCircuit() {
		int threshold = circuitBreakerProperties.failureThreshold();
		for (int i = 1; i <= threshold; i++) {
			ResponseEntity<AuthorizationResponse> failed = postAuthorization("pay-down-" + i, "tok_down");
			assertThat(failed.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
			assertThat(failed.getBody()).isNotNull();
			assertThat(failed.getBody().status()).isEqualTo(PaymentStatus.FAILED);
			assertThat(failed.getBody().failureReason()).isEqualTo(FailureReason.GATEWAY_ERROR);
		}
		assertThat(circuitBreaker.state()).isEqualTo(CircuitState.OPEN);
	}

	private ResponseEntity<AuthorizationResponse> postAuthorization(String idempotencyKey, String cardToken) {
		AuthorizationRequest body = new AuthorizationRequest(
				new BigDecimal("199.90"),
				"BRL",
				"loja-1",
				cardToken);
		return restClient.post()
				.uri("/payments/authorizations")
				.contentType(MediaType.APPLICATION_JSON)
				.header(AuthorizationController.IDEMPOTENCY_HEADER, idempotencyKey)
				.body(body)
				.exchange((request, response) -> ResponseEntity
						.status(response.getStatusCode())
						.headers(response.getHeaders())
						.body(response.bodyTo(AuthorizationResponse.class)));
	}

	private ResponseEntity<PaymentResponse> post(String uri, String idempotencyKey) {
		return restClient.post()
				.uri(uri)
				.header(AuthorizationController.IDEMPOTENCY_HEADER, idempotencyKey)
				.exchange((request, response) -> ResponseEntity
						.status(response.getStatusCode())
						.headers(response.getHeaders())
						.body(response.bodyTo(PaymentResponse.class)));
	}
}
