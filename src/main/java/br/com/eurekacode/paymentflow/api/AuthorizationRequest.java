package br.com.eurekacode.paymentflow.api;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

public record AuthorizationRequest(
		@NotNull @DecimalMin("0.01") BigDecimal amount,
		@NotBlank String currency,
		@NotBlank String merchantId,
		@NotBlank String cardToken) {
}
