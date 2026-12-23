package br.com.eurekacode.paymentflow.service;

import br.com.eurekacode.paymentflow.gateway.SimulatedGatewayLedger;
import org.springframework.stereotype.Component;

@Component
public class PaymentLabReset {

	private final AuthorizationService authorizationService;
	private final PaymentCommandProcessor commandProcessor;
	private final SimulatedGatewayLedger gatewayLedger;

	public PaymentLabReset(
			AuthorizationService authorizationService,
			PaymentCommandProcessor commandProcessor,
			SimulatedGatewayLedger gatewayLedger) {
		this.authorizationService = authorizationService;
		this.commandProcessor = commandProcessor;
		this.gatewayLedger = gatewayLedger;
	}

	public void reset() {
		authorizationService.reset();
		commandProcessor.reset();
		gatewayLedger.clear();
	}
}
