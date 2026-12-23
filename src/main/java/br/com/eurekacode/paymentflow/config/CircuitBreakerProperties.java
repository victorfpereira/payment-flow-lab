package br.com.eurekacode.paymentflow.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "payment.circuit")
public record CircuitBreakerProperties(
		int failureThreshold,
		Duration waitDuration) {

	public CircuitBreakerProperties {
		if (failureThreshold < 1) {
			throw new IllegalArgumentException("payment.circuit.failure-threshold must be at least 1");
		}
	}
}
