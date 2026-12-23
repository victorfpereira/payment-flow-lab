package br.com.eurekacode.paymentflow.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import br.com.eurekacode.paymentflow.GatewayTestProcess;
import br.com.eurekacode.paymentflow.PostgresTestSupport;
import br.com.eurekacode.paymentflow.config.PaymentGatewayProperties;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RestPaymentGatewayClientTest extends PostgresTestSupport {

	@LocalServerPort
	private int port;

	@Autowired
	private RestPaymentGatewayClient gatewayClient;

	@Autowired
	private PaymentGatewayProperties properties;

	@Autowired
	private GatewayCircuitBreaker circuitBreaker;

	@Test
	void retriesWithSameIdempotencyKeyAndDoesNotAuthorizeTwice() {
		circuitBreaker.reset();
		GatewayAuthorizationRequest request = new GatewayAuthorizationRequest(
				"tx-1",
				new BigDecimal("10.00"),
				"BRL",
				"loja-1",
				"tok_slow");

		assertThat(properties.baseUrl()).isEqualTo(GatewayTestProcess.baseUrl());
		assertThat(GatewayTestProcess.port()).isNotEqualTo(port);
		assertThatThrownBy(() -> gatewayClient.authorize("retry-key", request))
				.isInstanceOf(GatewayTimeoutException.class);

		assertThat(properties.maxAttempts()).isEqualTo(2);
		await().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
				assertThat(gatewayLedger.authorizationCount("retry-key")).isEqualTo(1));
	}
}
