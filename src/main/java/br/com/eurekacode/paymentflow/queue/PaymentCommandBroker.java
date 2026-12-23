package br.com.eurekacode.paymentflow.queue;

import br.com.eurekacode.paymentflow.config.PaymentBrokerConfig;
import br.com.eurekacode.paymentflow.domain.PaymentCommand;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class PaymentCommandBroker {

	private static final long WAIT_SECONDS = 15;

	private final RabbitTemplate rabbitTemplate;
	private final RabbitAdmin rabbitAdmin;
	private final ConcurrentHashMap<String, CompletableFuture<Object>> pending = new ConcurrentHashMap<>();

	public PaymentCommandBroker(RabbitTemplate rabbitTemplate, RabbitAdmin rabbitAdmin) {
		this.rabbitTemplate = rabbitTemplate;
		this.rabbitAdmin = rabbitAdmin;
	}

	public Object sendAndAwait(PaymentCommand command) {
		String correlationId = UUID.randomUUID().toString();
		CompletableFuture<Object> future = new CompletableFuture<>();
		pending.put(correlationId, future);
		try {
			publish(command, correlationId);
			return future.get(WAIT_SECONDS, TimeUnit.SECONDS);
		}
		catch (TimeoutException ex) {
			throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "Queue consumer did not finish");
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while waiting for queue consumer", ex);
		}
		catch (ExecutionException ex) {
			throw unwrap(ex);
		}
		finally {
			pending.remove(correlationId);
		}
	}

	public void publish(PaymentCommand command) {
		publish(command, null);
	}

	public void complete(String correlationId, Object result) {
		CompletableFuture<Object> future = futureFor(correlationId);
		if (future != null) {
			future.complete(result);
		}
	}

	public void fail(String correlationId, RuntimeException error) {
		CompletableFuture<Object> future = futureFor(correlationId);
		if (future != null) {
			future.completeExceptionally(error);
		}
	}

	public void clear() {
		pending.clear();
		rabbitAdmin.purgeQueue(PaymentBrokerConfig.COMMANDS_QUEUE, false);
	}

	private void publish(PaymentCommand command, String correlationId) {
		rabbitTemplate.convertAndSend(
				PaymentBrokerConfig.COMMANDS_EXCHANGE,
				PaymentBrokerConfig.COMMANDS_ROUTING_KEY,
				command,
				message -> withCorrelation(message, correlationId));
	}

	private Message withCorrelation(Message message, String correlationId) {
		if (correlationId != null) {
			message.getMessageProperties().setCorrelationId(correlationId);
		}
		return message;
	}

	private CompletableFuture<Object> futureFor(String correlationId) {
		if (correlationId == null || correlationId.isBlank()) {
			return null;
		}
		return pending.get(correlationId);
	}

	private RuntimeException unwrap(ExecutionException ex) {
		Throwable cause = ex.getCause();
		if (cause instanceof RuntimeException runtime) {
			return runtime;
		}
		return new IllegalStateException("Queue consumer failed", cause);
	}
}
