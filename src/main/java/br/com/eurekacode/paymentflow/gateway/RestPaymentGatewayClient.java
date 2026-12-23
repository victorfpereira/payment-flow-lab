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
	private final GatewayCircuitBreaker circuitBreaker;

	public RestPaymentGatewayClient(
			RestClient paymentGatewayRestClient,
			PaymentGatewayProperties properties,
			Environment environment,
			GatewayCircuitBreaker circuitBreaker) {
		this.restClient = paymentGatewayRestClient;
		this.properties = properties;
		this.environment = environment;
		this.circuitBreaker = circuitBreaker;
	}

	@Override
	public GatewayAuthorizationResponse authorize(String idempotencyKey, GatewayAuthorizationRequest request) {
		return circuitBreaker.execute(() -> withRetry(idempotencyKey, () -> callAuthorize(idempotencyKey, request)));
	}

	@Override
	public GatewayCaptureResponse capture(String idempotencyKey, GatewayCaptureRequest request) {
		return circuitBreaker.execute(() -> withRetry(idempotencyKey, () -> callCapture(idempotencyKey, request)));
	}

	@Override
	public GatewayRefundResponse refund(String idempotencyKey, GatewayRefundRequest request) {
		return circuitBreaker.execute(() -> withRetry(idempotencyKey, () -> callRefund(idempotencyKey, request)));
	}

	@Override
	public GatewayPaymentView find(String authorizationKey) {
		return circuitBreaker.execute(() -> inquire(authorizationKey));
	}

	private GatewayPaymentView inquire(String authorizationKey) {
		try {
			return restClient.get()
					.uri(gatewayBaseUrl() + "/payments/" + authorizationKey)
					.retrieve()
					.body(GatewayPaymentView.class);
		}
		catch (ResourceAccessException ex) {
			if (isTimeout(ex)) {
				throw new GatewayTimeoutException("Gateway inquiry timed out", ex);
			}
			throw new GatewayCommunicationException("Gateway is unreachable", ex);
		}
		catch (RestClientResponseException ex) {
			throw new GatewayCommunicationException("Gateway returned " + ex.getStatusCode(), ex);
		}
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

	private GatewayCaptureResponse callCapture(String idempotencyKey, GatewayCaptureRequest request) {
		try {
			return restClient.post()
					.uri(gatewayBaseUrl() + "/captures")
					.contentType(MediaType.APPLICATION_JSON)
					.header(SimulatedGatewayController.IDEMPOTENCY_HEADER, idempotencyKey)
					.body(request)
					.retrieve()
					.body(GatewayCaptureResponse.class);
		}
		catch (ResourceAccessException ex) {
			throw wrapAccessFailure(ex);
		}
		catch (RestClientResponseException ex) {
			throw new GatewayCommunicationException("Gateway returned " + ex.getStatusCode(), ex);
		}
	}

	private GatewayRefundResponse callRefund(String idempotencyKey, GatewayRefundRequest request) {
		try {
			return restClient.post()
					.uri(gatewayBaseUrl() + "/refunds")
					.contentType(MediaType.APPLICATION_JSON)
					.header(SimulatedGatewayController.IDEMPOTENCY_HEADER, idempotencyKey)
					.body(request)
					.retrieve()
					.body(GatewayRefundResponse.class);
		}
		catch (ResourceAccessException ex) {
			throw wrapAccessFailure(ex);
		}
		catch (RestClientResponseException ex) {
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
			catch (GatewayDeclinedException | GatewayCircuitOpenException ex) {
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
