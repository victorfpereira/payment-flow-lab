package br.com.eurekacode.paymentflow.domain;

import java.util.Optional;

public interface ProcessedCommandStore {

	Optional<Object> find(String commandId);

	void save(String commandId, Object result);

	void clear();
}
