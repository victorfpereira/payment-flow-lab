package br.com.eurekacode.paymentflow.gateway;

import br.com.eurekacode.paymentflow.config.CircuitBreakerProperties;
import java.time.Duration;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class GatewayCircuitBreaker {

	private static final Logger log = LoggerFactory.getLogger(GatewayCircuitBreaker.class);

	private final int failureThreshold;
	private final Duration waitDuration;
	private CircuitState state = CircuitState.CLOSED;
	private int consecutiveFailures;
	private long openedAtNanos;
	private boolean probeInFlight;

	public GatewayCircuitBreaker(CircuitBreakerProperties properties) {
		this.failureThreshold = properties.failureThreshold();
		this.waitDuration = properties.waitDuration();
	}

	public <T> T execute(Supplier<T> call) {
		beforeCall();
		try {
			T result = call.get();
			onSuccess();
			return result;
		}
		catch (GatewayDeclinedException ex) {
			onSuccess();
			throw ex;
		}
		catch (RuntimeException ex) {
			onFailure();
			throw ex;
		}
	}

	public synchronized CircuitState state() {
		refreshState();
		return state;
	}

	public synchronized void reset() {
		state = CircuitState.CLOSED;
		consecutiveFailures = 0;
		openedAtNanos = 0L;
		probeInFlight = false;
	}

	private synchronized void beforeCall() {
		refreshState();
		if (state == CircuitState.OPEN) {
			throw new GatewayCircuitOpenException();
		}
		if (state == CircuitState.HALF_OPEN) {
			if (probeInFlight) {
				throw new GatewayCircuitOpenException();
			}
			probeInFlight = true;
		}
	}

	private synchronized void onSuccess() {
		consecutiveFailures = 0;
		probeInFlight = false;
		if (state != CircuitState.CLOSED) {
			log.info("Gateway circuit closed after successful probe");
		}
		state = CircuitState.CLOSED;
	}

	private synchronized void onFailure() {
		consecutiveFailures++;
		probeInFlight = false;
		if (state == CircuitState.HALF_OPEN || consecutiveFailures >= failureThreshold) {
			state = CircuitState.OPEN;
			openedAtNanos = System.nanoTime();
			log.warn("Gateway circuit opened after {} consecutive failures", consecutiveFailures);
		}
	}

	private void refreshState() {
		if (state != CircuitState.OPEN) {
			return;
		}
		long elapsed = System.nanoTime() - openedAtNanos;
		if (elapsed >= waitDuration.toNanos()) {
			state = CircuitState.HALF_OPEN;
			log.info("Gateway circuit half-open; next call is a probe");
		}
	}
}
