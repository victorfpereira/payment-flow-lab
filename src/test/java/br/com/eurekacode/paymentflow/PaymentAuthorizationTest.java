package br.com.eurekacode.paymentflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import br.com.eurekacode.paymentflow.api.AuthorizationController;
import br.com.eurekacode.paymentflow.api.AuthorizationRequest;
import br.com.eurekacode.paymentflow.api.AuthorizationResponse;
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
class PaymentAuthorizationTest {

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
	void happyPathAuthorizesOnce() {
		ResponseEntity<AuthorizationResponse> response = post("pay-happy", "tok_visa");

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(response.getBody()).isNotNull();
		assertThat(response.getBody().status()).isEqualTo(PaymentStatus.AUTHORIZED);
		assertThat(response.getBody().authorizationCode()).startsWith("AUTH-");
		assertThat(gatewayLedger.authorizationCount("pay-happy")).isEqualTo(1);
	}

	@Test
	void timeoutMarksTransactionFailedWithoutDuplicatingAuthorization() {
		ResponseEntity<AuthorizationResponse> response = post("pay-timeout", "tok_slow");

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
		assertThat(response.getBody()).isNotNull();
		assertThat(response.getBody().status()).isEqualTo(PaymentStatus.FAILED);
		assertThat(response.getBody().failureReason()).isEqualTo(FailureReason.GATEWAY_TIMEOUT);

		await().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
				assertThat(gatewayLedger.authorizationCount("pay-timeout")).isEqualTo(1));
	}

	@Test
	void duplicateRequestReturnsStoredResponseWithoutAuthorizingTwice() {
		ResponseEntity<AuthorizationResponse> first = post("pay-dup", "tok_visa");
		ResponseEntity<AuthorizationResponse> second = post("pay-dup", "tok_visa");

		assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(second.getBody()).isEqualTo(first.getBody());
		assertThat(gatewayLedger.authorizationCount("pay-dup")).isEqualTo(1);
	}

	@Test
	void gatewayFailureMarksTransactionFailed() {
		ResponseEntity<AuthorizationResponse> response = post("pay-fail", "tok_fail");

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
		assertThat(response.getBody()).isNotNull();
		assertThat(response.getBody().status()).isEqualTo(PaymentStatus.FAILED);
		assertThat(response.getBody().failureReason()).isEqualTo(FailureReason.GATEWAY_DECLINED);
		assertThat(gatewayLedger.authorizationCount("pay-fail")).isZero();

		ResponseEntity<AuthorizationResponse> replay = post("pay-fail", "tok_fail");
		assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(replay.getBody()).isEqualTo(response.getBody());
	}

	private ResponseEntity<AuthorizationResponse> post(String idempotencyKey, String cardToken) {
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
}
