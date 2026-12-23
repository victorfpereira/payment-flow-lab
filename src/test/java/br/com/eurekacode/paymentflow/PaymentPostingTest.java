package br.com.eurekacode.paymentflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import br.com.eurekacode.paymentflow.api.AuthorizationController;
import br.com.eurekacode.paymentflow.api.AuthorizationRequest;
import br.com.eurekacode.paymentflow.api.AuthorizationResponse;
import br.com.eurekacode.paymentflow.api.PaymentResponse;
import br.com.eurekacode.paymentflow.domain.FailureReason;
import br.com.eurekacode.paymentflow.domain.PaymentStatus;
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
class PaymentPostingTest {

	@LocalServerPort
	private int port;

	@Autowired
	private SimulatedGatewayLedger gatewayLedger;

	@Autowired
	private AuthorizationService authorizationService;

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
	void successfulCapturePostsOnce() {
		authorize("pay-cap", "tok_visa");

		ResponseEntity<PaymentResponse> capture = post("/payments/pay-cap/captures", "cap-1");

		assertThat(capture.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(capture.getBody()).isNotNull();
		assertThat(capture.getBody().status()).isEqualTo(PaymentStatus.CAPTURED);
		assertThat(capture.getBody().captureId()).startsWith("CAP-");
		assertThat(gatewayLedger.captureCount("pay-cap")).isEqualTo(1);

		ResponseEntity<PaymentResponse> replay = post("/payments/pay-cap/captures", "cap-1");
		assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(replay.getBody()).isEqualTo(capture.getBody());
		assertThat(gatewayLedger.captureCount("pay-cap")).isEqualTo(1);
	}

	@Test
	void successfulRefundPostsOnce() {
		authorize("pay-ref", "tok_visa");
		post("/payments/pay-ref/captures", "cap-ref");

		ResponseEntity<PaymentResponse> refund = post("/payments/pay-ref/refunds", "ref-1");

		assertThat(refund.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(refund.getBody()).isNotNull();
		assertThat(refund.getBody().status()).isEqualTo(PaymentStatus.REFUNDED);
		assertThat(refund.getBody().refundId()).startsWith("REF-");
		assertThat(gatewayLedger.refundCount("pay-ref")).isEqualTo(1);

		ResponseEntity<PaymentResponse> replay = post("/payments/pay-ref/refunds", "ref-1");
		assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(replay.getBody()).isEqualTo(refund.getBody());
		assertThat(gatewayLedger.refundCount("pay-ref")).isEqualTo(1);
	}

	@Test
	void captureTimeoutLeavesGatewayCapturedAndLocalPending() {
		authorize("pay-split", "tok_slow_capture");

		ResponseEntity<PaymentResponse> capture = post("/payments/pay-split/captures", "cap-split");

		assertThat(capture.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
		assertThat(capture.getBody()).isNotNull();
		assertThat(capture.getBody().status()).isEqualTo(PaymentStatus.CAPTURE_PENDING);
		assertThat(capture.getBody().failureReason()).isEqualTo(FailureReason.CAPTURE_TIMEOUT);

		await().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
				assertThat(gatewayLedger.captureCount("pay-split")).isEqualTo(1));

		PaymentResponse local = get("pay-split");
		assertThat(local.status()).isEqualTo(PaymentStatus.CAPTURE_PENDING);
		assertThat(local.captureId()).isNull();
	}

	@Test
	void reconciliationAlignsLocalRecordWithGateway() {
		authorize("pay-rec", "tok_slow_capture");
		post("/payments/pay-rec/captures", "cap-rec");
		await().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
				assertThat(gatewayLedger.captureCount("pay-rec")).isEqualTo(1));

		PaymentResponse reconciled = restClient.post()
				.uri("/payments/pay-rec/reconcile")
				.retrieve()
				.body(PaymentResponse.class);

		assertThat(reconciled).isNotNull();
		assertThat(reconciled.status()).isEqualTo(PaymentStatus.CAPTURED);
		assertThat(reconciled.captureId()).startsWith("CAP-");
		assertThat(reconciled.failureReason()).isNull();
		assertThat(gatewayLedger.captureCount("pay-rec")).isEqualTo(1);
		assertThat(get("pay-rec")).isEqualTo(reconciled);
	}

	private void authorize(String idempotencyKey, String cardToken) {
		AuthorizationRequest body = new AuthorizationRequest(
				new BigDecimal("199.90"),
				"BRL",
				"loja-1",
				cardToken);
		ResponseEntity<AuthorizationResponse> response = restClient.post()
				.uri("/payments/authorizations")
				.contentType(MediaType.APPLICATION_JSON)
				.header(AuthorizationController.IDEMPOTENCY_HEADER, idempotencyKey)
				.body(body)
				.exchange((request, httpResponse) -> ResponseEntity
						.status(httpResponse.getStatusCode())
						.body(httpResponse.bodyTo(AuthorizationResponse.class)));
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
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

	private PaymentResponse get(String idempotencyKey) {
		return restClient.get()
				.uri("/payments/" + idempotencyKey)
				.retrieve()
				.body(PaymentResponse.class);
	}
}
