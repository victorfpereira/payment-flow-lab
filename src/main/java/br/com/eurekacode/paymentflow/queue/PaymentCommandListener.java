package br.com.eurekacode.paymentflow.queue;

import br.com.eurekacode.paymentflow.config.PaymentBrokerConfig;
import br.com.eurekacode.paymentflow.domain.PaymentCommand;
import br.com.eurekacode.paymentflow.service.PaymentCommandProcessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
public class PaymentCommandListener {

	private static final Logger log = LoggerFactory.getLogger(PaymentCommandListener.class);

	private final PaymentCommandProcessor commandProcessor;
	private final PaymentCommandBroker commandBroker;

	public PaymentCommandListener(PaymentCommandProcessor commandProcessor, PaymentCommandBroker commandBroker) {
		this.commandProcessor = commandProcessor;
		this.commandBroker = commandBroker;
	}

	@RabbitListener(queues = PaymentBrokerConfig.COMMANDS_QUEUE)
	public void onPaymentCommand(PaymentCommand command, Message message) {
		String correlationId = message.getMessageProperties().getCorrelationId();
		try {
			Object result = commandProcessor.consumeFromQueue(command);
			commandBroker.complete(correlationId, result);
		}
		catch (RuntimeException ex) {
			log.warn("Queue command failed commandId={}", command.commandId(), ex);
			commandBroker.fail(correlationId, ex);
		}
	}
}
