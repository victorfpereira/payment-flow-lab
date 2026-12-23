# Testes manuais

Roteiro para exercitar o sistema no Postman (ou equivalente). O smoke em curl continua no [README](../README.md).

## Como subir

Requisitos: Java 21, Docker, Maven pelo wrapper.

```bash
docker compose up -d
.\mvnw.cmd spring-boot:run
```

- API: [http://localhost:8080](http://localhost:8080)
- Postgres: `localhost:5433` (banco, usuário e senha `paymentlab`)

Espere o log de subida do Spring Boot antes de chamar a API. O Flyway aplica o schema no boot.

No Postman, use a URL base `http://localhost:8080`. Nas chamadas com body, envie `Content-Type: application/json`. Autorização, captura e estorno exigem o header `Idempotency-Key`.

## Chamadas no Postman

Use chaves novas se for repetir o roteiro no mesmo banco. O exemplo abaixo usa `pay-1`, `cap-1` e `ref-1`.

### 1. Autorizar

- Método: `POST`
- URL: `http://localhost:8080/payments/authorizations`
- Headers:
  - `Content-Type: application/json`
  - `Idempotency-Key: pay-1`
- Body (raw JSON):

```json
{
  "amount": 199.90,
  "currency": "BRL",
  "merchantId": "loja-1",
  "cardToken": "tok_visa"
}
```

Esperado: `201`, `status` = `AUTHORIZED`, `authorizationCode` começando com `AUTH-`.

### 2. Consultar

- Método: `GET`
- URL: `http://localhost:8080/payments/pay-1`

Esperado: `200`, o mesmo `transactionId` e o mesmo `AUTH-…` da autorização.

### 3. Reenviar a mesma autorização

Repita o `POST /payments/authorizations` com `Idempotency-Key: pay-1` e o mesmo body.

Esperado: `200`, o mesmo `authorizationCode`. A chave não autoriza de novo.

### 4. Capturar

- Método: `POST`
- URL: `http://localhost:8080/payments/pay-1/captures`
- Header: `Idempotency-Key: cap-1`

Esperado: `200`, `status` = `CAPTURED`, `captureId` começando com `CAP-`.

Reenviar a mesma captura com `cap-1` devolve `200` e o mesmo `captureId`.

### 5. Estornar

- Método: `POST`
- URL: `http://localhost:8080/payments/pay-1/refunds`
- Header: `Idempotency-Key: ref-1`

Esperado: `200`, `status` = `REFUNDED`, `refundId` começando com `REF-`.

### 6. Mesma autorização pela fila

- Método: `POST`
- URL: `http://localhost:8080/payments/queue/authorizations`
- Headers:
  - `Content-Type: application/json`
  - `Idempotency-Key: pay-1`
- Body: o mesmo JSON da autorização (`tok_visa`, `199.90`, `BRL`, `loja-1`)

Esperado: `200`, o mesmo `authorizationCode` da primeira autorização. A fila não autoriza de novo.

### 7. Recuperar e reconciliar

- Método: `POST`
- URL: `http://localhost:8080/payments/pay-1/recover`

- Método: `POST`
- URL: `http://localhost:8080/payments/pay-1/reconcile`

Esperado: `200`. Com o pagamento já `REFUNDED`, os dois lêem o gateway e mantêm o registro local alinhado, sem novo posting.

### 8. Saúde

- Método: `GET`
- URL: `http://localhost:8080/actuator/health`

Esperado: `200`, `"status":"UP"`.

## Tokens do simulador

Troque só o `cardToken` no body da autorização.

| Token | Efeito |
| --- | --- |
| `tok_visa` | aprova |
| `tok_fail` | recusa (`422`, `FAILED` / `GATEWAY_DECLINED`) |
| `tok_slow` | autorização lenta; o cliente estoura o timeout (`504`, `FAILED` / `GATEWAY_TIMEOUT`) |
| `tok_slow_capture` | captura lenta; local fica `CAPTURE_PENDING` |
| `tok_slow_refund` | estorno lento; local fica `REFUND_PENDING` |
| `tok_down` | gateway indisponível (`502`, `FAILED` / `GATEWAY_ERROR`) |

Três autorizações com `tok_down` e chaves diferentes abrem o circuit breaker. O POST seguinte falha rápido com `503` e `GATEWAY_CIRCUIT_OPEN`.

Para ver captura incerta: autorize com `tok_slow_capture` e chave nova, capture, depois `POST /payments/{chave}/reconcile`.

## O que esperar

- Replay da mesma `Idempotency-Key` **não** autoriza de novo: a segunda autorização de `pay-1` devolve `200` e o mesmo `AUTH-…`.
- A fila com a mesma chave devolve a **mesma** autorização: `POST /payments/queue/authorizations` com `pay-1` não cria outro `authorizationCode`.
- Timeout **não** vira sucesso. `tok_slow` responde `504`; `recover` só alinha o local se o gateway já tiver autorizado.
- Captura e estorno também são idempotentes pela chave da operação.

## Testes automatizados

```bash
.\mvnw.cmd test
```

Docker precisa estar em execução: os testes sobem um Postgres próprio com Testcontainers. O Compose (`localhost:5433`) é para a aplicação local, não para o Maven.
