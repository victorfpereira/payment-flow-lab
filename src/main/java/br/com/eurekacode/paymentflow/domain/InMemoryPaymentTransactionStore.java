package br.com.eurekacode.paymentflow.domain;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Repository;

@Repository
public class InMemoryPaymentTransactionStore implements PaymentTransactionStore {

	private final ConcurrentHashMap<String, PaymentTransaction> byIdempotencyKey = new ConcurrentHashMap<>();

	@Override
	public Optional<PaymentTransaction> findByIdempotencyKey(String idempotencyKey) {
		return Optional.ofNullable(byIdempotencyKey.get(idempotencyKey));
	}

	@Override
	public PaymentTransaction save(PaymentTransaction transaction) {
		byIdempotencyKey.put(transaction.getIdempotencyKey(), transaction);
		return transaction;
	}

	@Override
	public void clear() {
		byIdempotencyKey.clear();
	}
}
