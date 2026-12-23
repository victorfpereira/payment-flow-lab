# Testes manuais

Roteiro para exercitar o sistema no Postman (ou equivalente). O smoke em curl continua no [README](../README.md).

## Como subir

Requisitos: Java 21, Docker, Maven pelo wrapper.

```bash
docker compose up -d
```

O Compose sobe o Postgres **e** o RabbitMQ. Espere os dois healthchecks. Depois suba os dois processos, cada um no seu terminal.

Terminal 1 — gateway simulado:

```bash
.\mvnw.cmd -DskipTests process-classes org.codehaus.mojo:exec-maven-plugin:3.5.1:java -Dexec.mainClass=br.com.eurekacode.paymentgateway.SimulatedGatewayApplication
```

Terminal 2 — aplicação de pagamento:

```bash
.\mvnw.cmd spring-boot:run
```

- API de pagamento: [http://localhost:8080](http://localhost:8080)
- Gateway simulado: [http://localhost:8081](http://localhost:8081)
- Saúde do gateway: [http://localhost:8081/actuator/health](http://localhost:8081/actuator/health)
- Postgres: `localhost:5433` (banco, usuário e senha `paymentlab`)
- RabbitMQ AMQP: `localhost:5673` (`guest` / `guest`)
- RabbitMQ management: [http://localhost:15673](http://localhost:15673) (`guest` / `guest`) — fila `payment.commands`

Espere os dois Spring Boot subirem antes de chamar a API. O gateway precisa estar `UP`: timeout, retry e circuit breaker acontecem na chamada de rede para a porta `8081`. O Flyway aplica o schema no boot. Se o RabbitMQ não estiver no ar, a aplicação de pagamento não sobe. Se o gateway não estiver no ar, a autorização falha com erro de comunicação.

No Postman, use a URL base `http://localhost:8080`. Nas chamadas com body, envie `Content-Type: application/json`. Autorização, captura e estorno exigem o header `Idempotency-Key`. As rotas `/internal/gateway/*` ficam no processo do gateway, não na API de pagamento.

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

Por baixo, o POST publicou em `payment.commands` e o listener processou. No management (`http://localhost:15673`) a fila deve voltar a ficar vazia depois da resposta.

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

Confira também o gateway:

- Método: `GET`
- URL: `http://localhost:8081/actuator/health`

Esperado: `200`, `"status":"UP"`.

## Tokens do simulador

Troque só o `cardToken` no body da autorização.

| Token | Efeito |
| --- | --- |
| `tok_visa` | aprova |
| `tok_fail` | recusa (`422`, `FAILED` / `GATEWAY_DECLINED`) — resultado terminal |
| `tok_slow` | autorização lenta; o cliente estoura o timeout (`504`, `PENDING` / `GATEWAY_TIMEOUT`) — a mesma chave pode tentar de novo |
| `tok_slow_capture` | captura lenta; local fica `CAPTURE_PENDING` |
| `tok_slow_refund` | estorno lento; local fica `REFUND_PENDING` |
| `tok_down` | gateway indisponível (`502`, `PENDING` / `GATEWAY_ERROR`) — a mesma chave pode tentar de novo |

Três autorizações com `tok_down` e chaves diferentes abrem o circuit breaker. O POST seguinte falha rápido com `503`, `PENDING` e `GATEWAY_CIRCUIT_OPEN`. Essa chave também pode tentar de novo quando o circuito fechar.

## Captura incerta

Use chaves `pay-cap-slow` e `cap-slow`.

1. Autorize: `POST /payments/authorizations`, `Idempotency-Key: pay-cap-slow`, body igual ao da seção 1 com `"cardToken": "tok_slow_capture"`. Esperado: `201`, `AUTHORIZED`.
2. Capture: `POST /payments/pay-cap-slow/captures`, `Idempotency-Key: cap-slow`. Esperado: `504`, `status` = `CAPTURE_PENDING`.
3. Espere cerca de 2 segundos.
4. Consulte: `GET /payments/pay-cap-slow`. Esperado: ainda `CAPTURE_PENDING`, `captureId` vazio.
5. Reconcilie: `POST /payments/pay-cap-slow/reconcile`. Esperado: `200`, `CAPTURED`, `captureId` começando com `CAP-`.
6. Recupere: `POST /payments/pay-cap-slow/recover`. Esperado: continua `CAPTURED`, o mesmo `CAP-…`. Não há segunda captura.

## Estorno incerto

Use chaves `pay-ref-slow`, `cap-ref-slow` e `ref-slow`.

1. Autorize: `POST /payments/authorizations`, `Idempotency-Key: pay-ref-slow`, body igual ao da seção 1 com `"cardToken": "tok_slow_refund"`. Esperado: `201`, `AUTHORIZED`.
2. Capture: `POST /payments/pay-ref-slow/captures`, `Idempotency-Key: cap-ref-slow`. Esperado: `200`, `CAPTURED`.
3. Estorne: `POST /payments/pay-ref-slow/refunds`, `Idempotency-Key: ref-slow`. Esperado: `504`, `status` = `REFUND_PENDING`.
4. Espere cerca de 2 segundos.
5. Consulte: `GET /payments/pay-ref-slow`. Esperado: ainda `REFUND_PENDING`, `refundId` vazio.
6. Reconcilie: `POST /payments/pay-ref-slow/reconcile`. Esperado: `200`, `REFUNDED`, `refundId` começando com `REF-`. Não há segundo estorno.

Para ver o mesmo fechamento pelo recover, repita os passos 1 a 5 com `pay-ref-recover` / `cap-ref-recover` / `ref-recover` e, no passo 6, chame `POST /payments/pay-ref-recover/recover`. Esperado: `REFUNDED` e um único `REF-…`.

## API e fila ao mesmo tempo

Chegadas simultâneas da mesma chave estão nos testes automatizados (`PaymentConcurrencyTest`). No Postman:

1. Prepare duas requests de autorização com a mesma `Idempotency-Key: pay-conc-1` e o mesmo body (`tok_visa`).
2. Uma vai para `POST /payments/authorizations`. A outra vai para `POST /payments/queue/authorizations` (essa passa pelo RabbitMQ).
3. Envie as duas o mais junto possível.
4. As duas devem voltar `AUTHORIZED` com o **mesmo** `AUTH-…`. Consultar `GET /payments/pay-conc-1` confirma um único pagamento.

Repita o mesmo par com captura (`POST /payments/pay-conc-1/captures` e `POST /payments/queue/pay-conc-1/captures`, mesma `Idempotency-Key: cap-conc-1`). As duas devem devolver o mesmo `CAP-…`.

O mesmo vale para o estorno: `POST /payments/pay-conc-1/refunds` e `POST /payments/queue/pay-conc-1/refunds` com `Idempotency-Key: ref-conc-1` devem devolver o mesmo `REF-…`.

## Timeout: a mesma chave pode tentar de novo

1. `POST /payments/authorizations` com `Idempotency-Key: pay-slow-1` e `cardToken: tok_slow`.
2. Esperado: `504`, `status` = `PENDING`, `failureReason` = `GATEWAY_TIMEOUT`.
3. `GET /payments/pay-slow-1` — esperado: `200`, ainda `PENDING`.
4. Espere cerca de 2 segundos (o gateway termina a autorização lenta).
5. Repita o mesmo POST com `pay-slow-1` e `tok_slow`.
6. Esperado: `201`, `AUTHORIZED`, `authorizationCode` `AUTH-…`. Não há segunda autorização.

Atalho pelo recover, com outra chave `pay-slow-2`:

1. Autorize `pay-slow-2` com `tok_slow` — `504` / `PENDING`.
2. Espere cerca de 2 segundos.
3. `POST /payments/pay-slow-2/recover` — esperado: `AUTHORIZED`.
4. `POST /payments/authorizations` de novo com `pay-slow-2` — esperado: `200` e o mesmo `AUTH-…`, não o timeout antigo.

## Recusa: o replay continua recusado

1. `POST /payments/authorizations` com `Idempotency-Key: pay-fail-1` e `cardToken: tok_fail`.
2. Esperado: `422`, `FAILED`, `GATEWAY_DECLINED`.
3. Repita o mesmo POST com `pay-fail-1`.
4. Esperado: `200` e o mesmo body de recusa. O cartão não é tentado de novo.

## O que esperar

- Replay da mesma `Idempotency-Key` **não** autoriza de novo: a segunda autorização de `pay-1` devolve `200` e o mesmo `AUTH-…`.
- A fila com a mesma chave devolve a **mesma** autorização: `POST /payments/queue/authorizations` com `pay-1` publica no RabbitMQ e não cria outro `authorizationCode`.
- Timeout **não** vira sucesso e **não** congela a chave: `tok_slow` responde `504` com `PENDING`. A lentidão está no processo `8081`; o pagamento só vê o timeout da chamada. Reenviar a mesma chave, depois que o gateway concluiu, autoriza uma vez. `recover` alinha o local; o POST seguinte devolve `AUTHORIZED`, não o timeout antigo.
- Recusa **é** terminal: `tok_fail` grava `FAILED`; o replay devolve a recusa.
- Captura e estorno também são idempotentes pela chave da operação.
- Captura ou estorno lentos **não** viram sucesso no timeout. `reconcile` ou `recover` alinham o local com o gateway, sem segundo posting.

## Testes automatizados

```bash
.\mvnw.cmd test
```

Docker precisa estar em execução: os testes sobem Postgres e RabbitMQ próprios com Testcontainers e iniciam o gateway simulado em outra JVM. O Compose (Postgres `localhost:5433`, RabbitMQ `localhost:5673`) é para o lab local, não para o Maven.
