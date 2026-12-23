package br.com.eurekacode.paymentflow.service;

import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

@Component
public class PaymentLockRegistry {

	private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

	public Object lockFor(String idempotencyKey) {
		return locks.computeIfAbsent(idempotencyKey, key -> new Object());
	}

	public void clear() {
		locks.clear();
	}
}
