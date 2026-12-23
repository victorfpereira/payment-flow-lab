package br.com.eurekacode.paymentflow.queue;

import br.com.eurekacode.paymentflow.domain.PaymentCommand;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.springframework.stereotype.Component;

@Component
public class PaymentCommandQueue {

	private final ConcurrentLinkedQueue<PaymentCommand> commands = new ConcurrentLinkedQueue<>();

	public void publish(PaymentCommand command) {
		commands.add(command);
	}

	public PaymentCommand poll() {
		return commands.poll();
	}

	public List<PaymentCommand> drain() {
		List<PaymentCommand> drained = new ArrayList<>();
		PaymentCommand command;
		while ((command = commands.poll()) != null) {
			drained.add(command);
		}
		return drained;
	}

	public void clear() {
		commands.clear();
	}
}
