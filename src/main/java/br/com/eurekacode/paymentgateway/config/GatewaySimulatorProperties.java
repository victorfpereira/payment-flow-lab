package br.com.eurekacode.paymentgateway.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "gateway.simulator")
public record GatewaySimulatorProperties(
		String failToken,
		String slowToken,
		Duration slowDelay,
		String captureSlowToken,
		String refundSlowToken,
		Duration postSlowDelay,
		String downToken) {
}
