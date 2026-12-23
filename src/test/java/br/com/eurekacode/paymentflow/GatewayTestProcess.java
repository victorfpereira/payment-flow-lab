package br.com.eurekacode.paymentflow;

import br.com.eurekacode.paymentgateway.SimulatedGatewayApplication;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.web.client.RestClient;

public final class GatewayTestProcess {

	private static Process process;
	private static int port;

	private GatewayTestProcess() {
	}

	static synchronized void start() {
		if (process != null && process.isAlive()) {
			return;
		}
		port = freePort();
		ProcessBuilder builder = new ProcessBuilder(javaBinary(), "@" + argumentFile());
		builder.redirectErrorStream(true);
		builder.redirectOutput(ProcessBuilder.Redirect.INHERIT);
		try {
			process = builder.start();
		}
		catch (IOException ex) {
			throw new IllegalStateException("Could not start simulated gateway process", ex);
		}
		Runtime.getRuntime().addShutdownHook(new Thread(GatewayTestProcess::stop));
		waitUntilHealthy();
	}

	public static int port() {
		return port;
	}

	public static String baseUrl() {
		return "http://127.0.0.1:" + port + "/internal/gateway";
	}

	static synchronized void stop() {
		if (process == null) {
			return;
		}
		process.destroy();
		try {
			if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
				process.destroyForcibly();
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			process.destroyForcibly();
		}
		process = null;
	}

	private static Path argumentFile() {
		List<String> arguments = new ArrayList<>();
		arguments.add("-cp");
		arguments.add(testClasspath());
		arguments.add(SimulatedGatewayApplication.class.getName());
		arguments.add("--server.port=" + port);
		arguments.add("--spring.datasource.url=" + PostgresTestSupport.POSTGRES.getJdbcUrl());
		arguments.add("--spring.datasource.username=" + PostgresTestSupport.POSTGRES.getUsername());
		arguments.add("--spring.datasource.password=" + PostgresTestSupport.POSTGRES.getPassword());
		arguments.add("--spring.autoconfigure.exclude=org.springframework.boot.rabbitmq.autoconfigure.RabbitAutoConfiguration,org.springframework.boot.rabbitmq.autoconfigure.health.RabbitHealthContributorAutoConfiguration,org.springframework.boot.rabbitmq.autoconfigure.metrics.RabbitMetricsAutoConfiguration");
		arguments.add("--gateway.simulator.fail-token=tok_fail");
		arguments.add("--gateway.simulator.slow-token=tok_slow");
		arguments.add("--gateway.simulator.slow-delay=1s");
		arguments.add("--gateway.simulator.capture-slow-token=tok_slow_capture");
		arguments.add("--gateway.simulator.refund-slow-token=tok_slow_refund");
		arguments.add("--gateway.simulator.post-slow-delay=1s");
		arguments.add("--gateway.simulator.down-token=tok_down");
		try {
			Path file = Files.createTempFile("payment-gateway-", ".args");
			file.toFile().deleteOnExit();
			StringBuilder content = new StringBuilder();
			for (String argument : arguments) {
				content.append(quote(argument)).append(System.lineSeparator());
			}
			Files.writeString(file, content);
			return file;
		}
		catch (IOException ex) {
			throw new IllegalStateException("Could not write gateway argument file", ex);
		}
	}

	private static String quote(String argument) {
		return '"' + argument.replace("\\", "/").replace("\"", "\\\"") + '"';
	}

	private static void waitUntilHealthy() {
		RestClient client = RestClient.builder()
				.baseUrl("http://127.0.0.1:" + port)
				.build();
		Instant deadline = Instant.now().plus(Duration.ofSeconds(40));
		RuntimeException lastFailure = null;
		while (Instant.now().isBefore(deadline)) {
			if (process != null && !process.isAlive()) {
				throw new IllegalStateException("Simulated gateway process exited before becoming healthy");
			}
			try {
				client.get()
						.uri("/actuator/health")
						.retrieve()
						.toBodilessEntity();
				return;
			}
			catch (RuntimeException ex) {
				lastFailure = ex;
				sleepBriefly();
			}
		}
		throw new IllegalStateException("Simulated gateway did not become healthy", lastFailure);
	}

	private static void sleepBriefly() {
		try {
			Thread.sleep(250);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while waiting for simulated gateway", ex);
		}
	}

	private static int freePort() {
		try (ServerSocket socket = new ServerSocket(0)) {
			return socket.getLocalPort();
		}
		catch (IOException ex) {
			throw new IllegalStateException("Could not allocate gateway port", ex);
		}
	}

	private static String testClasspath() {
		String surefireClasspath = System.getProperty("surefire.test.class.path");
		if (surefireClasspath != null && !surefireClasspath.isBlank()) {
			return surefireClasspath;
		}
		return System.getProperty("java.class.path");
	}

	private static String javaBinary() {
		String executable = System.getProperty("os.name").toLowerCase().contains("win") ? "java.exe" : "java";
		return Path.of(System.getProperty("java.home"), "bin", executable).toString();
	}
}
