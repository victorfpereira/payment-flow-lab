package br.com.eurekacode.paymentflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import br.com.eurekacode.paymentflow.api.AuthorizationController;
import br.com.eurekacode.paymentflow.api.AuthorizationRequest;
import br.com.eurekacode.paymentflow.api.AuthorizationResponse;
import br.com.eurekacode.paymentflow.api.PaymentResponse;
import br.com.eurekacode.paymentflow.domain.PaymentStatus;
import br.com.eurekacode.paymentflow.domain.ProcessedCommandStore;
import br.com.eurekacode.paymentflow.gateway.SimulatedGatewayLedger;
import br.com.eurekacode.paymentflow.service.PaymentLabReset;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

class PaymentPersistenceRestartTest extends PostgresTestSupport {

	@Test
	void authorizedPaymentSurvivesRestartAndReplayDoesNotAuthorizeAgain() {
		AuthorizationResponse authorized;
		try (ConfigurableApplicationContext first = startApplication()) {
			reset(first);
			RestClient client = client(first);
			ResponseEntity<AuthorizationResponse> created = postAuthorization(client, "pay-persist", "tok_visa");
			assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
			authorized = created.getBody();
			assertThat(authorized).isNotNull();
			assertSurvivingAuthorization(first, "pay-persist", authorized.authorizationCode());
		}

		try (ConfigurableApplicationContext restarted = startApplication()) {
			assertSurvivingAuthorization(restarted, "pay-persist", authorized.authorizationCode());

			RestClient client = client(restarted);
			PaymentResponse recovered = client.post()
					.uri("/payments/pay-persist/recover")
					.retrieve()
					.body(PaymentResponse.class);
			assertThat(recovered).isNotNull();
			assertThat(recovered.status()).isEqualTo(PaymentStatus.AUTHORIZED);
			assertThat(recovered.authorizationCode()).isEqualTo(authorized.authorizationCode());
			assertThat(restarted.getBean(SimulatedGatewayLedger.class).authorizationCount("pay-persist")).isEqualTo(1);

			ResponseEntity<AuthorizationResponse> replay = postAuthorization(client, "pay-persist", "tok_visa");
			assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.OK);
			assertThat(replay.getBody()).isEqualTo(authorized);
			assertThat(restarted.getBean(SimulatedGatewayLedger.class).authorizationCount("pay-persist")).isEqualTo(1);
		}
	}

	@Test
	void capturePendingSurvivesRestartAndReconcileDoesNotCaptureAgain() {
		try (ConfigurableApplicationContext first = startApplication()) {
			reset(first);
			RestClient client = client(first);
			assertThat(postAuthorization(client, "pay-persist-cap", "tok_slow_capture").getStatusCode())
					.isEqualTo(HttpStatus.CREATED);

			ResponseEntity<PaymentResponse> capture = post(client, "/payments/pay-persist-cap/captures", "cap-persist");
			assertThat(capture.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
			assertThat(capture.getBody()).isNotNull();
			assertThat(capture.getBody().status()).isEqualTo(PaymentStatus.CAPTURE_PENDING);

			await().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
					assertThat(first.getBean(SimulatedGatewayLedger.class).captureCount("pay-persist-cap")).isEqualTo(1));
			assertPendingCapture(first);
		}

		try (ConfigurableApplicationContext restarted = startApplication()) {
			assertPendingCapture(restarted);

			PaymentResponse reconciled = client(restarted).post()
					.uri("/payments/pay-persist-cap/reconcile")
					.retrieve()
					.body(PaymentResponse.class);
			assertThat(reconciled).isNotNull();
			assertThat(reconciled.status()).isEqualTo(PaymentStatus.CAPTURED);
			assertThat(reconciled.captureId()).startsWith("CAP-");
			assertThat(restarted.getBean(SimulatedGatewayLedger.class).captureCount("pay-persist-cap")).isEqualTo(1);
			assertThat(restarted.getBean(SimulatedGatewayLedger.class).authorizationCount("pay-persist-cap")).isEqualTo(1);
		}
	}

	private ConfigurableApplicationContext startApplication() {
		return new SpringApplicationBuilder(PaymentFlowLabApplication.class)
				.properties(
						"server.port=0",
						"spring.datasource.url=" + POSTGRES.getJdbcUrl(),
						"spring.datasource.username=" + POSTGRES.getUsername(),
						"spring.datasource.password=" + POSTGRES.getPassword(),
						"spring.rabbitmq.host=" + RABBIT.getHost(),
						"spring.rabbitmq.port=" + RABBIT.getAmqpPort(),
						"spring.rabbitmq.username=" + RABBIT.getAdminUsername(),
						"spring.rabbitmq.password=" + RABBIT.getAdminPassword())
				.run();
	}

	private void reset(ConfigurableApplicationContext context) {
		context.getBean(PaymentLabReset.class).reset();
	}

	private RestClient client(ConfigurableApplicationContext context) {
		Integer port = context.getEnvironment().getProperty("local.server.port", Integer.class);
		return RestClient.builder()
				.baseUrl("http://127.0.0.1:" + port)
				.build();
	}

	private void assertSurvivingAuthorization(
			ConfigurableApplicationContext context,
			String paymentKey,
			String authorizationCode) {
		PaymentResponse local = client(context).get()
				.uri("/payments/" + paymentKey)
				.retrieve()
				.body(PaymentResponse.class);
		assertThat(local).isNotNull();
		assertThat(local.status()).isEqualTo(PaymentStatus.AUTHORIZED);
		assertThat(local.authorizationCode()).isEqualTo(authorizationCode);
		assertThat(context.getBean(ProcessedCommandStore.class).find("AUTHORIZE:" + paymentKey)).isPresent();
		assertThat(context.getBean(SimulatedGatewayLedger.class).authorizationCount(paymentKey)).isEqualTo(1);
	}

	private void assertPendingCapture(ConfigurableApplicationContext context) {
		PaymentResponse local = client(context).get()
				.uri("/payments/pay-persist-cap")
				.retrieve()
				.body(PaymentResponse.class);
		assertThat(local).isNotNull();
		assertThat(local.status()).isEqualTo(PaymentStatus.CAPTURE_PENDING);
		assertThat(local.captureId()).isNull();
		assertThat(context.getBean(ProcessedCommandStore.class).find("AUTHORIZE:pay-persist-cap")).isPresent();
		assertThat(context.getBean(ProcessedCommandStore.class).find("CAPTURE:pay-persist-cap:cap-persist")).isEmpty();
		assertThat(context.getBean(SimulatedGatewayLedger.class).authorizationCount("pay-persist-cap")).isEqualTo(1);
		assertThat(context.getBean(SimulatedGatewayLedger.class).captureCount("pay-persist-cap")).isEqualTo(1);
	}

	private ResponseEntity<AuthorizationResponse> postAuthorization(
			RestClient restClient,
			String idempotencyKey,
			String cardToken) {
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

	private ResponseEntity<PaymentResponse> post(RestClient restClient, String uri, String idempotencyKey) {
		return restClient.post()
				.uri(uri)
				.header(AuthorizationController.IDEMPOTENCY_HEADER, idempotencyKey)
				.exchange((request, response) -> ResponseEntity
						.status(response.getStatusCode())
						.headers(response.getHeaders())
						.body(response.bodyTo(PaymentResponse.class)));
	}
}
