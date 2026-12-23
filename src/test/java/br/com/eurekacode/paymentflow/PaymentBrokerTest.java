package br.com.eurekacode.paymentflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import br.com.eurekacode.paymentflow.api.AuthorizationController;
import br.com.eurekacode.paymentflow.api.AuthorizationRequest;
import br.com.eurekacode.paymentflow.api.AuthorizationResponse;
import br.com.eurekacode.paymentflow.api.PaymentResponse;
import br.com.eurekacode.paymentflow.domain.CommandSource;
import br.com.eurekacode.paymentflow.domain.PaymentCommand;
import br.com.eurekacode.paymentflow.domain.PaymentStatus;
import br.com.eurekacode.paymentflow.gateway.SimulatedGatewayLedger;
import br.com.eurekacode.paymentflow.queue.PaymentCommandBroker;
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
class PaymentBrokerTest extends PostgresTestSupport {

	@LocalServerPort
	private int port;

	@Autowired
	private SimulatedGatewayLedger gatewayLedger;

	@Autowired
	private PaymentLabReset paymentLabReset;

	@Autowired
	private PaymentCommandBroker commandBroker;

	private RestClient restClient;

	@BeforeEach
	void resetState() {
		paymentLabReset.reset();
		restClient = RestClient.builder()
				.baseUrl("http://127.0.0.1:" + port)
				.build();
	}

	@Test
	void brokerConsumerAuthorizesPublishedCommand() {
		commandBroker.publish(PaymentCommand.authorize(CommandSource.QUEUE, "pay-broker-direct", request("tok_visa")));

		await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
			PaymentResponse local = get("pay-broker-direct");
			assertThat(local.status()).isEqualTo(PaymentStatus.AUTHORIZED);
			assertThat(local.authorizationCode()).startsWith("AUTH-");
		});
		assertThat(gatewayLedger.authorizationCount("pay-broker-direct")).isEqualTo(1);
	}

	@Test
	void apiThenBrokerDoesNotAuthorizeTwice() {
		ResponseEntity<AuthorizationResponse> api = postAuthorization("/payments/authorizations", "pay-broker-api", "tok_visa");
		assertThat(api.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(api.getBody()).isNotNull();

		commandBroker.publish(PaymentCommand.authorize(CommandSource.QUEUE, "pay-broker-api", request("tok_visa")));

		await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
				assertThat(get("pay-broker-api").authorizationCode()).isEqualTo(api.getBody().authorizationCode()));
		assertThat(gatewayLedger.authorizationCount("pay-broker-api")).isEqualTo(1);

		ResponseEntity<AuthorizationResponse> queue = postAuthorization(
				"/payments/queue/authorizations",
				"pay-broker-api",
				"tok_visa");
		assertThat(queue.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(queue.getBody()).isEqualTo(api.getBody());
		assertThat(gatewayLedger.authorizationCount("pay-broker-api")).isEqualTo(1);
	}

	@Test
	void brokerThenApiDoesNotAuthorizeTwice() {
		commandBroker.publish(PaymentCommand.authorize(CommandSource.QUEUE, "pay-broker-queue", request("tok_visa")));

		await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
				assertThat(get("pay-broker-queue").status()).isEqualTo(PaymentStatus.AUTHORIZED));
		PaymentResponse consumed = get("pay-broker-queue");

		ResponseEntity<AuthorizationResponse> api = postAuthorization(
				"/payments/authorizations",
				"pay-broker-queue",
				"tok_visa");
		assertThat(api.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(api.getBody()).isNotNull();
		assertThat(api.getBody().authorizationCode()).isEqualTo(consumed.authorizationCode());
		assertThat(gatewayLedger.authorizationCount("pay-broker-queue")).isEqualTo(1);
	}

	@Test
	void apiThenBrokerDoesNotCaptureTwice() {
		authorize("pay-broker-cap", "tok_visa");
		ResponseEntity<PaymentResponse> apiCapture = post("/payments/pay-broker-cap/captures", "cap-broker");
		assertThat(apiCapture.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(apiCapture.getBody()).isNotNull();

		commandBroker.publish(PaymentCommand.capture(CommandSource.QUEUE, "pay-broker-cap", "cap-broker"));

		await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
				assertThat(get("pay-broker-cap").captureId()).isEqualTo(apiCapture.getBody().captureId()));
		assertThat(gatewayLedger.captureCount("pay-broker-cap")).isEqualTo(1);

		ResponseEntity<PaymentResponse> queueCapture = post("/payments/queue/pay-broker-cap/captures", "cap-broker");
		assertThat(queueCapture.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(queueCapture.getBody()).isEqualTo(apiCapture.getBody());
		assertThat(gatewayLedger.captureCount("pay-broker-cap")).isEqualTo(1);
	}

	@Test
	void apiThenBrokerDoesNotRefundTwice() {
		authorize("pay-broker-ref", "tok_visa");
		assertThat(post("/payments/pay-broker-ref/captures", "cap-broker-ref").getStatusCode()).isEqualTo(HttpStatus.OK);

		ResponseEntity<PaymentResponse> apiRefund = post("/payments/pay-broker-ref/refunds", "ref-broker");
		assertThat(apiRefund.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(apiRefund.getBody()).isNotNull();

		commandBroker.publish(PaymentCommand.refund(CommandSource.QUEUE, "pay-broker-ref", "ref-broker"));

		await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
				assertThat(get("pay-broker-ref").refundId()).isEqualTo(apiRefund.getBody().refundId()));
		assertThat(gatewayLedger.refundCount("pay-broker-ref")).isEqualTo(1);

		ResponseEntity<PaymentResponse> queueRefund = post("/payments/queue/pay-broker-ref/refunds", "ref-broker");
		assertThat(queueRefund.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(queueRefund.getBody()).isEqualTo(apiRefund.getBody());
		assertThat(gatewayLedger.refundCount("pay-broker-ref")).isEqualTo(1);
	}

	private void authorize(String idempotencyKey, String cardToken) {
		assertThat(postAuthorization("/payments/authorizations", idempotencyKey, cardToken).getStatusCode())
				.isEqualTo(HttpStatus.CREATED);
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

	private PaymentResponse get(String idempotencyKey) {
		return restClient.get()
				.uri("/payments/" + idempotencyKey)
				.retrieve()
				.body(PaymentResponse.class);
	}

	private AuthorizationRequest request(String cardToken) {
		return new AuthorizationRequest(new BigDecimal("199.90"), "BRL", "loja-1", cardToken);
	}
}
