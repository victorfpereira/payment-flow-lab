package br.com.eurekacode.paymentflow.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PaymentBrokerConfig {

	public static final String COMMANDS_QUEUE = "payment.commands";
	public static final String COMMANDS_EXCHANGE = "payment.commands";
	public static final String COMMANDS_ROUTING_KEY = "payment.commands";

	@Bean
	Queue paymentCommandsQueue() {
		return QueueBuilder.durable(COMMANDS_QUEUE).build();
	}

	@Bean
	DirectExchange paymentCommandsExchange() {
		return new DirectExchange(COMMANDS_EXCHANGE);
	}

	@Bean
	Binding paymentCommandsBinding(Queue paymentCommandsQueue, DirectExchange paymentCommandsExchange) {
		return BindingBuilder.bind(paymentCommandsQueue)
				.to(paymentCommandsExchange)
				.with(COMMANDS_ROUTING_KEY);
	}

	@Bean
	MessageConverter jacksonMessageConverter() {
		return new JacksonJsonMessageConverter(
				"br.com.eurekacode.paymentflow.domain",
				"br.com.eurekacode.paymentflow.api");
	}

	@Bean
	RabbitAdmin rabbitAdmin(ConnectionFactory connectionFactory) {
		return new RabbitAdmin(connectionFactory);
	}
}
