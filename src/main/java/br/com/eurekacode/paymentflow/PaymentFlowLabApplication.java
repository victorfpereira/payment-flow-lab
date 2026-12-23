package br.com.eurekacode.paymentflow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class PaymentFlowLabApplication {

	public static void main(String[] args) {
		SpringApplication.run(PaymentFlowLabApplication.class, args);
	}
}
