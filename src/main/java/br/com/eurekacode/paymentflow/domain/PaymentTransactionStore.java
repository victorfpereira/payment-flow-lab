package br.com.eurekacode.paymentflow.domain;

import java.util.Optional;

public interface PaymentTransactionStore {

	Optional<PaymentTransaction> findByIdempotencyKey(String idempotencyKey);

	PaymentTransaction save(PaymentTransaction transaction);

	void clear();
}
