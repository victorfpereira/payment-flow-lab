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
class PaymentPostingTest extends PostgresTestSupport {

	@LocalServerPort
	private int port;

	@Autowired
	private SimulatedGatewayLedger gatewayLedger;

	@Autowired
	private PaymentLabReset paymentLabReset;

	private RestClient restClient;

	@BeforeEach
	void resetState() {
		paymentLabReset.reset();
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

	@Test
	void recoverAlignsUncertainCaptureWithoutCapturingAgain() {
		authorize("pay-rec-cap", "tok_slow_capture");
		post("/payments/pay-rec-cap/captures", "cap-recover");
		await().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
				assertThat(gatewayLedger.captureCount("pay-rec-cap")).isEqualTo(1));
		assertThat(get("pay-rec-cap").status()).isEqualTo(PaymentStatus.CAPTURE_PENDING);

		PaymentResponse recovered = restClient.post()
				.uri("/payments/pay-rec-cap/recover")
				.retrieve()
				.body(PaymentResponse.class);

		assertThat(recovered).isNotNull();
		assertThat(recovered.status()).isEqualTo(PaymentStatus.CAPTURED);
		assertThat(recovered.captureId()).startsWith("CAP-");
		assertThat(gatewayLedger.captureCount("pay-rec-cap")).isEqualTo(1);
		assertThat(get("pay-rec-cap")).isEqualTo(recovered);
	}

	@Test
	void refundTimeoutLeavesGatewayRefundedAndLocalPending() {
		authorize("pay-ref-slow", "tok_slow_refund");
		assertThat(post("/payments/pay-ref-slow/captures", "cap-ref-slow").getStatusCode()).isEqualTo(HttpStatus.OK);

		ResponseEntity<PaymentResponse> refund = post("/payments/pay-ref-slow/refunds", "ref-slow");

		assertThat(refund.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
		assertThat(refund.getBody()).isNotNull();
		assertThat(refund.getBody().status()).isEqualTo(PaymentStatus.REFUND_PENDING);
		assertThat(refund.getBody().failureReason()).isEqualTo(FailureReason.REFUND_TIMEOUT);

		await().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
				assertThat(gatewayLedger.refundCount("pay-ref-slow")).isEqualTo(1));

		PaymentResponse local = get("pay-ref-slow");
		assertThat(local.status()).isEqualTo(PaymentStatus.REFUND_PENDING);
		assertThat(local.refundId()).isNull();
	}

	@Test
	void reconciliationAlignsUncertainRefundWithoutRefundingAgain() {
		authorize("pay-ref-rec", "tok_slow_refund");
		assertThat(post("/payments/pay-ref-rec/captures", "cap-ref-rec").getStatusCode()).isEqualTo(HttpStatus.OK);
		post("/payments/pay-ref-rec/refunds", "ref-rec");
		await().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
				assertThat(gatewayLedger.refundCount("pay-ref-rec")).isEqualTo(1));

		PaymentResponse reconciled = restClient.post()
				.uri("/payments/pay-ref-rec/reconcile")
				.retrieve()
				.body(PaymentResponse.class);

		assertThat(reconciled).isNotNull();
		assertThat(reconciled.status()).isEqualTo(PaymentStatus.REFUNDED);
		assertThat(reconciled.refundId()).startsWith("REF-");
		assertThat(reconciled.failureReason()).isNull();
		assertThat(gatewayLedger.refundCount("pay-ref-rec")).isEqualTo(1);
		assertThat(get("pay-ref-rec")).isEqualTo(reconciled);
	}

	@Test
	void recoverAlignsUncertainRefundWithoutRefundingAgain() {
		authorize("pay-ref-recover", "tok_slow_refund");
		assertThat(post("/payments/pay-ref-recover/captures", "cap-ref-recover").getStatusCode())
				.isEqualTo(HttpStatus.OK);
		post("/payments/pay-ref-recover/refunds", "ref-recover");
		await().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
				assertThat(gatewayLedger.refundCount("pay-ref-recover")).isEqualTo(1));
		assertThat(get("pay-ref-recover").status()).isEqualTo(PaymentStatus.REFUND_PENDING);

		PaymentResponse recovered = restClient.post()
				.uri("/payments/pay-ref-recover/recover")
				.retrieve()
				.body(PaymentResponse.class);

		assertThat(recovered).isNotNull();
		assertThat(recovered.status()).isEqualTo(PaymentStatus.REFUNDED);
		assertThat(recovered.refundId()).startsWith("REF-");
		assertThat(gatewayLedger.refundCount("pay-ref-recover")).isEqualTo(1);
		assertThat(get("pay-ref-recover")).isEqualTo(recovered);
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
