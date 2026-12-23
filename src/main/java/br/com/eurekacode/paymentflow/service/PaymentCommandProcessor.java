package br.com.eurekacode.paymentflow.service;

import br.com.eurekacode.paymentflow.api.AuthorizationRequest;
import br.com.eurekacode.paymentflow.api.PaymentResponse;
import br.com.eurekacode.paymentflow.domain.CommandSource;
import br.com.eurekacode.paymentflow.domain.PaymentCommand;
import br.com.eurekacode.paymentflow.domain.PaymentStatus;
import br.com.eurekacode.paymentflow.domain.ProcessedCommandStore;
import br.com.eurekacode.paymentflow.queue.PaymentCommandBroker;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class PaymentCommandProcessor {

	private static final Logger log = LoggerFactory.getLogger(PaymentCommandProcessor.class);

	private final AuthorizationService authorizationService;
	private final PaymentPostingService paymentPostingService;
	private final PaymentRecoveryService paymentRecoveryService;
	private final ProcessedCommandStore processedCommands;
	private final PaymentCommandBroker commandBroker;
	private final PaymentLockRegistry locks;

	public PaymentCommandProcessor(
			AuthorizationService authorizationService,
			PaymentPostingService paymentPostingService,
			PaymentRecoveryService paymentRecoveryService,
			ProcessedCommandStore processedCommands,
			PaymentCommandBroker commandBroker,
			PaymentLockRegistry locks) {
		this.authorizationService = authorizationService;
		this.paymentPostingService = paymentPostingService;
		this.paymentRecoveryService = paymentRecoveryService;
		this.processedCommands = processedCommands;
		this.commandBroker = commandBroker;
		this.locks = locks;
	}

	public AuthorizationResult authorizeFromApi(String paymentKey, AuthorizationRequest request) {
		return (AuthorizationResult) process(PaymentCommand.authorize(CommandSource.API, paymentKey, request));
	}

	public PostingResult captureFromApi(String paymentKey, String captureKey) {
		return (PostingResult) process(PaymentCommand.capture(CommandSource.API, paymentKey, captureKey));
	}

	public PostingResult refundFromApi(String paymentKey, String refundKey) {
		return (PostingResult) process(PaymentCommand.refund(CommandSource.API, paymentKey, refundKey));
	}

	public PaymentResponse recoverFromApi(String paymentKey) {
		return (PaymentResponse) process(PaymentCommand.recover(CommandSource.API, paymentKey));
	}

	public Object acceptFromQueue(PaymentCommand command) {
		return commandBroker.sendAndAwait(command);
	}

	public Object consumeFromQueue(PaymentCommand command) {
		return process(command);
	}

	public void reset() {
		processedCommands.clear();
		commandBroker.clear();
	}

	private Object process(PaymentCommand command) {
		synchronized (locks.lockFor(command.paymentKey())) {
			Optional<Object> stored = processedCommands.find(command.commandId());
			if (stored.isPresent()) {
				log.info(
						"Duplicate command ignored commandId={} source={}",
						command.commandId(),
						command.source());
				return replay(stored.get());
			}

			Object result = dispatch(command);
			if (isSettled(command, result)) {
				processedCommands.save(command.commandId(), result);
			}
			log.info(
					"Processed commandId={} type={} source={}",
					command.commandId(),
					command.type(),
					command.source());
			return result;
		}
	}

	private Object dispatch(PaymentCommand command) {
		return switch (command.type()) {
			case AUTHORIZE -> authorizationService.authorize(command.paymentKey(), command.authorizationRequest());
			case CAPTURE -> paymentPostingService.capture(command.paymentKey(), command.operationKey());
			case REFUND -> paymentPostingService.refund(command.paymentKey(), command.operationKey());
			case RECOVER -> paymentRecoveryService.recover(command.paymentKey());
		};
	}

	private Object replay(Object stored) {
		if (stored instanceof AuthorizationResult authorization) {
			return AuthorizationResult.replayed(authorization.body());
		}
		if (stored instanceof PostingResult posting) {
			return PostingResult.replayed(posting.body());
		}
		return stored;
	}

	private boolean isSettled(PaymentCommand command, Object result) {
		PaymentStatus status = statusOf(result);
		return switch (command.type()) {
			case AUTHORIZE -> status == PaymentStatus.AUTHORIZED || status == PaymentStatus.FAILED;
			case CAPTURE -> status == PaymentStatus.CAPTURED || status == PaymentStatus.REFUNDED;
			case REFUND -> status == PaymentStatus.REFUNDED;
			case RECOVER -> status != PaymentStatus.PENDING
					&& status != PaymentStatus.CAPTURE_PENDING
					&& status != PaymentStatus.REFUND_PENDING;
		};
	}

	private PaymentStatus statusOf(Object result) {
		if (result instanceof AuthorizationResult authorization) {
			return authorization.body().status();
		}
		if (result instanceof PostingResult posting) {
			return posting.body().status();
		}
		if (result instanceof PaymentResponse payment) {
			return payment.status();
		}
		return PaymentStatus.PENDING;
	}
}
