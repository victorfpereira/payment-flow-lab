package br.com.eurekacode.paymentflow.service;

import br.com.eurekacode.paymentflow.config.PaymentGatewayProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class PaymentLabReset {

	private final AuthorizationService authorizationService;
	private final PaymentCommandProcessor commandProcessor;
	private final RestClient restClient;
	private final PaymentGatewayProperties gatewayProperties;

	public PaymentLabReset(
			AuthorizationService authorizationService,
			PaymentCommandProcessor commandProcessor,
			RestClient paymentGatewayRestClient,
			PaymentGatewayProperties gatewayProperties) {
		this.authorizationService = authorizationService;
		this.commandProcessor = commandProcessor;
		this.restClient = paymentGatewayRestClient;
		this.gatewayProperties = gatewayProperties;
	}

	public void reset() {
		authorizationService.reset();
		commandProcessor.reset();
		restClient.post()
				.uri(gatewayResetUrl())
				.retrieve()
				.toBodilessEntity();
	}

	private String gatewayResetUrl() {
		String baseUrl = gatewayProperties.baseUrl();
		if (baseUrl.endsWith("/")) {
			return baseUrl + "reset";
		}
		return baseUrl + "/reset";
	}
}
