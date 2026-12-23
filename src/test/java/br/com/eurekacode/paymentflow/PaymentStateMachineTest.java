package br.com.eurekacode.paymentflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import br.com.eurekacode.paymentflow.api.AuthorizationController;
import br.com.eurekacode.paymentflow.api.AuthorizationRequest;
import br.com.eurekacode.paymentflow.api.AuthorizationResponse;
import br.com.eurekacode.paymentflow.api.PaymentResponse;
import br.com.eurekacode.paymentflow.domain.FailureReason;
import br.com.eurekacode.paymentflow.domain.PaymentStatus;
import br.com.eurekacode.paymentflow.domain.PaymentTransaction;
import br.com.eurekacode.paymentflow.domain.PaymentTransactionStore;
import br.com.eurekacode.paymentflow.gateway.GatewayAuthorizationRequest;
import br.com.eurekacode.paymentflow.gateway.SimulatedGatewayController;
import br.com.eurekacode.paymentflow.gateway.SimulatedGatewayLedger;
import br.com.eurekacode.paymentflow.service.PaymentLabReset;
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
class PaymentStateMachineTest extends PostgresTestSupport {

	@LocalServerPort
	private int port;

	@Autowired
	private SimulatedGatewayLedger gatewayLedger;

	@Autowired
	private PaymentLabReset paymentLabReset;

	@Autowired
	private PaymentTransactionStore transactionStore;

	private RestClient restClient;

	@BeforeEach
	void resetState() {
		paymentLabReset.reset();
		restClient = RestClient.builder()
				.baseUrl("http://127.0.0.1:" + port)
				.build();
	}

	@Test
	void apiThenQueueDoesNotAuthorizeTwice() {
		ResponseEntity<AuthorizationResponse> api = postAuthorization("/payments/authorizations", "pay-api-queue", "tok_visa");
		assertThat(api.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(gatewayLedger.authorizationCount("pay-api-queue")).isEqualTo(1);

		ResponseEntity<AuthorizationResponse> queue = postAuthorization(
				"/payments/queue/authorizations",
				"pay-api-queue",
				"tok_visa");

		assertThat(queue.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(queue.getBody()).isEqualTo(api.getBody());
		assertThat(gatewayLedger.authorizationCount("pay-api-queue")).isEqualTo(1);
	}

	@Test
	void queueThenApiDoesNotAuthorizeTwice() {
		ResponseEntity<AuthorizationResponse> queue = postAuthorization(
				"/payments/queue/authorizations",
				"pay-queue-api",
				"tok_visa");
		assertThat(queue.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(gatewayLedger.authorizationCount("pay-queue-api")).isEqualTo(1);

		ResponseEntity<AuthorizationResponse> api = postAuthorization("/payments/authorizations", "pay-queue-api", "tok_visa");

		assertThat(api.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(api.getBody()).isEqualTo(queue.getBody());
		assertThat(gatewayLedger.authorizationCount("pay-queue-api")).isEqualTo(1);
	}

	@Test
	void apiThenQueueDoesNotCaptureTwice() {
		assertThat(postAuthorization("/payments/authorizations", "pay-cap-dup", "tok_visa").getStatusCode())
				.isEqualTo(HttpStatus.CREATED);

		ResponseEntity<PaymentResponse> apiCapture = post("/payments/pay-cap-dup/captures", "cap-dup");
		assertThat(apiCapture.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(apiCapture.getBody()).isNotNull();
		assertThat(apiCapture.getBody().status()).isEqualTo(PaymentStatus.CAPTURED);
		assertThat(gatewayLedger.captureCount("pay-cap-dup")).isEqualTo(1);

		ResponseEntity<PaymentResponse> queueCapture = post("/payments/queue/pay-cap-dup/captures", "cap-dup");
		assertThat(queueCapture.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(queueCapture.getBody()).isEqualTo(apiCapture.getBody());
		assertThat(gatewayLedger.captureCount("pay-cap-dup")).isEqualTo(1);
	}

	@Test
	void recoverAlignsPendingLocalStateWithGatewayAuthorization() {
		AuthorizationRequest request = request("tok_visa");
		PaymentTransaction pending = PaymentTransaction.pending("pay-recover-pending", request);
		transactionStore.save(pending);

		restClient.post()
				.uri("/internal/gateway/authorizations")
				.contentType(MediaType.APPLICATION_JSON)
				.header(SimulatedGatewayController.IDEMPOTENCY_HEADER, "pay-recover-pending")
				.body(new GatewayAuthorizationRequest(
						pending.getId(),
						request.amount(),
						request.currency(),
						request.merchantId(),
						request.cardToken()))
				.retrieve()
				.toBodilessEntity();

		assertThat(gatewayLedger.authorizationCount("pay-recover-pending")).isEqualTo(1);
		assertThat(transactionStore.findByIdempotencyKey("pay-recover-pending"))
				.get()
				.extracting(PaymentTransaction::getStatus)
				.isEqualTo(PaymentStatus.PENDING);

		PaymentResponse recovered = restClient.post()
				.uri("/payments/pay-recover-pending/recover")
				.retrieve()
				.body(PaymentResponse.class);

		assertThat(recovered).isNotNull();
		assertThat(recovered.status()).isEqualTo(PaymentStatus.AUTHORIZED);
		assertThat(recovered.authorizationCode()).startsWith("AUTH-");
		assertThat(gatewayLedger.authorizationCount("pay-recover-pending")).isEqualTo(1);

		PaymentResponse replay = restClient.post()
				.uri("/payments/queue/pay-recover-pending/recover")
				.retrieve()
				.body(PaymentResponse.class);
		assertThat(replay).isEqualTo(recovered);
		assertThat(gatewayLedger.authorizationCount("pay-recover-pending")).isEqualTo(1);
	}

	@Test
	void recoverAlignsTimeoutAuthorizationWhenGatewayAlreadyApproved() {
		ResponseEntity<AuthorizationResponse> timeout = postAuthorization(
				"/payments/authorizations",
				"pay-recover-timeout",
				"tok_slow");
		assertThat(timeout.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
		assertThat(timeout.getBody()).isNotNull();
		assertThat(timeout.getBody().status()).isEqualTo(PaymentStatus.PENDING);
		assertThat(timeout.getBody().failureReason()).isEqualTo(FailureReason.GATEWAY_TIMEOUT);

		await().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
				assertThat(gatewayLedger.authorizationCount("pay-recover-timeout")).isEqualTo(1));

		PaymentResponse recovered = restClient.post()
				.uri("/payments/pay-recover-timeout/recover")
				.retrieve()
				.body(PaymentResponse.class);

		assertThat(recovered).isNotNull();
		assertThat(recovered.status()).isEqualTo(PaymentStatus.AUTHORIZED);
		assertThat(recovered.authorizationCode()).startsWith("AUTH-");
		assertThat(recovered.failureReason()).isNull();
		assertThat(gatewayLedger.authorizationCount("pay-recover-timeout")).isEqualTo(1);
	}

	private ResponseEntity<AuthorizationResponse> postAuthorization(String uri, String idempotencyKey, String cardToken) {
		return restClient.post()
				.uri(uri)
				.contentType(MediaType.APPLICATION_JSON)
				.header(AuthorizationController.IDEMPOTENCY_HEADER, idempotencyKey)
				.body(request(cardToken))
				.exchange((httpRequest, response) -> ResponseEntity
						.status(response.getStatusCode())
						.headers(response.getHeaders())
						.body(response.bodyTo(AuthorizationResponse.class)));
	}

	private ResponseEntity<PaymentResponse> post(String uri, String idempotencyKey) {
		return restClient.post()
				.uri(uri)
				.header(AuthorizationController.IDEMPOTENCY_HEADER, idempotencyKey)
				.exchange((httpRequest, response) -> ResponseEntity
						.status(response.getStatusCode())
						.headers(response.getHeaders())
						.body(response.bodyTo(PaymentResponse.class)));
	}

	private AuthorizationRequest request(String cardToken) {
		return new AuthorizationRequest(new BigDecimal("199.90"), "BRL", "loja-1", cardToken);
	}
}
