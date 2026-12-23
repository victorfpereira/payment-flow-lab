package br.com.eurekacode.paymentflow.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "payment.gateway")
public record PaymentGatewayProperties(
		String baseUrl,
		Duration connectTimeout,
		Duration readTimeout,
		int maxAttempts) {

	public PaymentGatewayProperties {
		if (baseUrl == null || baseUrl.isBlank()) {
			throw new IllegalArgumentException("payment.gateway.base-url is required");
		}
		if (maxAttempts < 1) {
			throw new IllegalArgumentException("payment.gateway.max-attempts must be at least 1");
		}
	}
}
