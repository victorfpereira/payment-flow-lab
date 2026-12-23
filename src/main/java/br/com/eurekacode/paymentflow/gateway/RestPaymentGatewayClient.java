package br.com.eurekacode.paymentflow.gateway;

import br.com.eurekacode.paymentflow.config.PaymentGatewayProperties;
import java.net.http.HttpTimeoutException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

@Component
public class RestPaymentGatewayClient implements PaymentGatewayClient {

	private static final Logger log = LoggerFactory.getLogger(RestPaymentGatewayClient.class);

	private final RestClient restClient;
	private final PaymentGatewayProperties properties;
	private final Environment environment;

	public RestPaymentGatewayClient(
			RestClient paymentGatewayRestClient,
			PaymentGatewayProperties properties,
			Environment environment) {
		this.restClient = paymentGatewayRestClient;
		this.properties = properties;
		this.environment = environment;
	}

	@Override
	public GatewayAuthorizationResponse authorize(String idempotencyKey, GatewayAuthorizationRequest request) {
		return withRetry(idempotencyKey, () -> callAuthorize(idempotencyKey, request));
	}

	private GatewayAuthorizationResponse callAuthorize(String idempotencyKey, GatewayAuthorizationRequest request) {
		try {
			return restClient.post()
					.uri(gatewayBaseUrl() + "/authorizations")
					.contentType(MediaType.APPLICATION_JSON)
					.header(SimulatedGatewayController.IDEMPOTENCY_HEADER, idempotencyKey)
					.body(request)
					.retrieve()
					.onStatus(status -> status.value() == HttpStatus.UNPROCESSABLE_CONTENT.value(), (req, res) -> {
						throw new GatewayDeclinedException("Gateway declined the authorization");
					})
					.body(GatewayAuthorizationResponse.class);
		}
		catch (GatewayDeclinedException ex) {
			throw ex;
		}
		catch (ResourceAccessException ex) {
			throw wrapAccessFailure(ex);
		}
		catch (RestClientResponseException ex) {
			if (ex.getStatusCode().value() == HttpStatus.UNPROCESSABLE_CONTENT.value()) {
				throw new GatewayDeclinedException("Gateway declined the authorization");
			}
			throw new GatewayCommunicationException("Gateway returned " + ex.getStatusCode(), ex);
		}
	}

	private <T> T withRetry(String idempotencyKey, Supplier<T> call) {
		RuntimeException lastFailure = null;
		int maxAttempts = properties.maxAttempts();
		for (int attempt = 1; attempt <= maxAttempts; attempt++) {
			try {
				return call.get();
			}
			catch (GatewayDeclinedException ex) {
				throw ex;
			}
			catch (GatewayTimeoutException | GatewayCommunicationException ex) {
				lastFailure = ex;
				log.warn(
						"Gateway attempt {}/{} failed for key={}: {}",
						attempt,
						maxAttempts,
						idempotencyKey,
						ex.getMessage());
			}
		}
		if (lastFailure instanceof GatewayTimeoutException timeout) {
			throw timeout;
		}
		throw lastFailure != null
				? lastFailure
				: new GatewayCommunicationException("Gateway call failed", null);
	}

	private RuntimeException wrapAccessFailure(ResourceAccessException ex) {
		if (isTimeout(ex)) {
			return new GatewayTimeoutException("Gateway call timed out", ex);
		}
		return new GatewayCommunicationException("Gateway is unreachable", ex);
	}

	private String gatewayBaseUrl() {
		String port = environment.getProperty("local.server.port", environment.getProperty("server.port", "8080"));
		return "http://127.0.0.1:" + port + "/internal/gateway";
	}

	private boolean isTimeout(Throwable error) {
		Throwable current = error;
		while (current != null) {
			if (current instanceof HttpTimeoutException
					|| current instanceof java.net.SocketTimeoutException
					|| current.getClass().getSimpleName().contains("Timeout")) {
				return true;
			}
			current = current.getCause();
		}
		return false;
	}
}
