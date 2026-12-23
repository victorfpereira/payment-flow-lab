package br.com.eurekacode.paymentflow.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "payment.gateway")
public record PaymentGatewayProperties(
		Duration connectTimeout,
		Duration readTimeout,
		int maxAttempts,
		String failToken,
		String slowToken,
		Duration slowDelay,
		String captureSlowToken,
		String refundSlowToken,
		Duration postSlowDelay,
		String downToken) {

	public PaymentGatewayProperties {
		if (maxAttempts < 1) {
			throw new IllegalArgumentException("payment.gateway.max-attempts must be at least 1");
		}
	}
}
