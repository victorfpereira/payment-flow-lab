package br.com.eurekacode.paymentflow.domain;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Repository;

@Repository
public class InMemoryProcessedCommandStore implements ProcessedCommandStore {

	private final ConcurrentHashMap<String, Object> byCommandId = new ConcurrentHashMap<>();

	@Override
	public Optional<Object> find(String commandId) {
		return Optional.ofNullable(byCommandId.get(commandId));
	}

	@Override
	public void save(String commandId, Object result) {
		byCommandId.put(commandId, result);
	}

	@Override
	public void clear() {
		byCommandId.clear();
	}
}
