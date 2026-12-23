package br.com.eurekacode.paymentflow.gateway;

public interface PaymentGatewayClient {

	GatewayAuthorizationResponse authorize(String idempotencyKey, GatewayAuthorizationRequest request);

	GatewayCaptureResponse capture(String idempotencyKey, GatewayCaptureRequest request);

	GatewayRefundResponse refund(String idempotencyKey, GatewayRefundRequest request);

	GatewayPaymentView find(String authorizationKey);
}
