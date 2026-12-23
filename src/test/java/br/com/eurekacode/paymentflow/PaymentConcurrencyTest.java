package br.com.eurekacode.paymentflow;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.eurekacode.paymentflow.api.AuthorizationController;
import br.com.eurekacode.paymentflow.api.AuthorizationRequest;
import br.com.eurekacode.paymentflow.api.AuthorizationResponse;
import br.com.eurekacode.paymentflow.api.PaymentResponse;
import br.com.eurekacode.paymentflow.domain.PaymentStatus;
import br.com.eurekacode.paymentflow.gateway.SimulatedGatewayLedger;
import br.com.eurekacode.paymentflow.service.PaymentLabReset;
import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
class PaymentConcurrencyTest extends PostgresTestSupport {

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
	void concurrentApiAndQueueAuthorizationsDoNotAuthorizeTwice() throws Exception {
		List<ResponseEntity<AuthorizationResponse>> responses = runTogether(
				() -> postAuthorization("/payments/authorizations", "pay-conc-auth", "tok_visa"),
				() -> postAuthorization("/payments/queue/authorizations", "pay-conc-auth", "tok_visa"));

		assertThat(responses).allSatisfy(response -> {
			assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
			assertThat(response.getBody()).isNotNull();
			assertThat(response.getBody().status()).isEqualTo(PaymentStatus.AUTHORIZED);
			assertThat(response.getBody().authorizationCode()).startsWith("AUTH-");
		});
		assertThat(responses.get(0).getBody().authorizationCode())
				.isEqualTo(responses.get(1).getBody().authorizationCode());
		assertThat(gatewayLedger.authorizationCount("pay-conc-auth")).isEqualTo(1);
	}

	@Test
	void concurrentCapturesDoNotPostTwice() throws Exception {
		authorize("pay-conc-cap", "tok_visa");

		List<ResponseEntity<PaymentResponse>> responses = runTogether(
				() -> post("/payments/pay-conc-cap/captures", "cap-conc"),
				() -> post("/payments/queue/pay-conc-cap/captures", "cap-conc"));

		assertThat(responses).allSatisfy(response -> {
			assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
			assertThat(response.getBody()).isNotNull();
			assertThat(response.getBody().status()).isEqualTo(PaymentStatus.CAPTURED);
			assertThat(response.getBody().captureId()).startsWith("CAP-");
		});
		assertThat(responses.get(0).getBody().captureId()).isEqualTo(responses.get(1).getBody().captureId());
		assertThat(gatewayLedger.captureCount("pay-conc-cap")).isEqualTo(1);
	}

	@Test
	void concurrentRefundsDoNotPostTwice() throws Exception {
		authorize("pay-conc-ref", "tok_visa");
		assertThat(post("/payments/pay-conc-ref/captures", "cap-conc-ref").getStatusCode()).isEqualTo(HttpStatus.OK);

		List<ResponseEntity<PaymentResponse>> responses = runTogether(
				() -> post("/payments/pay-conc-ref/refunds", "ref-conc"),
				() -> post("/payments/queue/pay-conc-ref/refunds", "ref-conc"));

		assertThat(responses).allSatisfy(response -> {
			assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
			assertThat(response.getBody()).isNotNull();
			assertThat(response.getBody().status()).isEqualTo(PaymentStatus.REFUNDED);
			assertThat(response.getBody().refundId()).startsWith("REF-");
		});
		assertThat(responses.get(0).getBody().refundId()).isEqualTo(responses.get(1).getBody().refundId());
		assertThat(gatewayLedger.refundCount("pay-conc-ref")).isEqualTo(1);
	}

	@Test
	void concurrentCaptureAndRefundDoNotPostTwice() throws Exception {
		authorize("pay-conc-both", "tok_visa");

		List<ResponseEntity<PaymentResponse>> responses = runTogether(
				() -> post("/payments/pay-conc-both/captures", "cap-both"),
				() -> post("/payments/pay-conc-both/refunds", "ref-both"));

		ResponseEntity<PaymentResponse> capture = responses.get(0);
		ResponseEntity<PaymentResponse> refund = responses.get(1);

		assertThat(gatewayLedger.captureCount("pay-conc-both")).isEqualTo(1);
		assertThat(gatewayLedger.refundCount("pay-conc-both")).isLessThanOrEqualTo(1);
		assertThat(capture.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(capture.getBody()).isNotNull();
		assertThat(capture.getBody().captureId()).startsWith("CAP-");

		if (refund.getStatusCode() == HttpStatus.CONFLICT) {
			ResponseEntity<PaymentResponse> retry = post("/payments/pay-conc-both/refunds", "ref-both");
			assertThat(retry.getStatusCode()).isEqualTo(HttpStatus.OK);
			assertThat(retry.getBody()).isNotNull();
			assertThat(retry.getBody().status()).isEqualTo(PaymentStatus.REFUNDED);
		}
		else {
			assertThat(refund.getStatusCode()).isEqualTo(HttpStatus.OK);
			assertThat(refund.getBody()).isNotNull();
			assertThat(refund.getBody().status()).isEqualTo(PaymentStatus.REFUNDED);
		}
		assertThat(gatewayLedger.captureCount("pay-conc-both")).isEqualTo(1);
		assertThat(gatewayLedger.refundCount("pay-conc-both")).isEqualTo(1);
		assertThat(get("pay-conc-both").status()).isEqualTo(PaymentStatus.REFUNDED);
	}

	private void authorize(String idempotencyKey, String cardToken) {
		ResponseEntity<AuthorizationResponse> response = postAuthorization(
				"/payments/authorizations",
				idempotencyKey,
				cardToken);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
	}

	private ResponseEntity<AuthorizationResponse> postAuthorization(String uri, String idempotencyKey, String cardToken) {
		AuthorizationRequest body = new AuthorizationRequest(
				new BigDecimal("199.90"),
				"BRL",
				"loja-1",
				cardToken);
		return restClient.post()
				.uri(uri)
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

	private PaymentResponse get(String idempotencyKey) {
		return restClient.get()
				.uri("/payments/" + idempotencyKey)
				.retrieve()
				.body(PaymentResponse.class);
	}

	@SafeVarargs
	private <T> List<T> runTogether(Callable<T>... tasks) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(tasks.length);
		try {
			List<Future<T>> futures = pool.invokeAll(List.of(tasks));
			return futures.stream().map(this::resultOf).toList();
		}
		finally {
			pool.shutdownNow();
		}
	}

	private <T> T resultOf(Future<T> future) {
		try {
			return future.get();
		}
		catch (Exception ex) {
			throw new IllegalStateException("Concurrent request failed", ex);
		}
	}
}
