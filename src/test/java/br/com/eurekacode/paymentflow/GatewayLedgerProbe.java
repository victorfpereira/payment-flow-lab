package br.com.eurekacode.paymentflow;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

public final class GatewayLedgerProbe {

	public int authorizationCount(String authorizationKey) {
		return count(authorizationKey, "authorization_count");
	}

	public int captureCount(String authorizationKey) {
		return count(authorizationKey, "capture_count");
	}

	public int refundCount(String authorizationKey) {
		return count(authorizationKey, "refund_count");
	}

	private int count(String authorizationKey, String column) {
		String sql = "SELECT " + column + " FROM gateway_ledger WHERE authorization_key = ?";
		try (Connection connection = DriverManager.getConnection(
				PostgresTestSupport.POSTGRES.getJdbcUrl(),
				PostgresTestSupport.POSTGRES.getUsername(),
				PostgresTestSupport.POSTGRES.getPassword());
				PreparedStatement statement = connection.prepareStatement(sql)) {
			statement.setString(1, authorizationKey);
			try (ResultSet result = statement.executeQuery()) {
				return result.next() ? result.getInt(1) : 0;
			}
		}
		catch (SQLException ex) {
			throw new IllegalStateException("Could not read gateway ledger", ex);
		}
	}
}
