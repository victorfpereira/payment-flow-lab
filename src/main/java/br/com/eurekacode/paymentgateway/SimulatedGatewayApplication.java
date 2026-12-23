package br.com.eurekacode.paymentgateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class SimulatedGatewayApplication {

	public static void main(String[] args) {
		SpringApplication application = new SpringApplication(SimulatedGatewayApplication.class);
		application.setAdditionalProfiles("gateway");
		application.run(args);
	}
}
