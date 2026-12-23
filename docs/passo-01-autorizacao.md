# Passo 1 — Autorização de pagamento

## O que foi feito

1. **API de autorização**
   - `POST /payments/authorizations` exige o header `Idempotency-Key`.
   - Body: `amount`, `currency`, `merchantId`, `cardToken`.
   - Primeira conclusão: `201` se `AUTHORIZED`; `422` se o gateway recusou (`UNPROCESSABLE_CONTENT`); `504` se esgotou o timeout.
   - Reenvio da mesma chave e do mesmo body: `200` com a resposta gravada, sem nova autorização.
   - Mesma chave com body diferente: `409`.
   - `GET /payments/{idempotencyKey}` consulta o resultado.

2. **Gateway simulado** (mesmo processo)
   - `POST /internal/gateway/authorizations`, também com `Idempotency-Key`.
   - `tok_visa` aprova, `tok_fail` recusa, `tok_slow` atrasa além do timeout do cliente.

3. **Timeout e retry**
   - `RestClient` com `connect-timeout` e `read-timeout`.
   - Até `max-attempts` (padrão 2) em timeout ou falha de comunicação.
   - Recusa (`422`) **não** é retentada.
   - Cada tentativa reenvia a mesma chave ao gateway.

4. **Testes**
   - Caminho feliz, timeout, pedido duplicado, falha do gateway.
   - Unidade no `AuthorizationService` (Mockito) e retry no cliente HTTP.

## Decisões tomadas

| Decisão | Por quê |
| --- | --- |
| **Header `Idempotency-Key` obrigatório** | Autorização é efeito colateral no cartão. POST sem chave deixa o cliente sem contrato de reenvio. Header é o padrão de APIs de pagamento. |
| **Guardar a resposta e devolver no replay** | O cliente precisa do mesmo `transactionId` e status. Recalcular poderia divergir se o gateway mudasse de ideia. |
| **Gateway também idempotente** | Retry depois de timeout só é seguro se o adquirente reconhecer a mesma chave. Sem isso, retry = segunda autorização. |
| **Retry limitado, sem circuit breaker** | Timeout isolado merece uma segunda tentativa. Abrir o circuito é o passo seguinte, de propósito. |
| **Timeout marca `FAILED` / `GATEWAY_TIMEOUT`** | O passo 1 precisa de um estado observável. O lab **não** finge que timeout = recusa definitiva do emissor; o motivo deixa isso explícito. |
| **Store em memória** | Postgres/Redis entram quando captura, fila ou restart importarem. YAGNI neste passo. |
| **Gateway no mesmo app** | Smoke e teste sem segundo processo. O cliente HTTP ainda exercita timeout de verdade. |
| **Lock por chave** | Dois POSTs simultâneos com a mesma chave esperam o primeiro terminar, em vez de autorizar em paralelo. |

## Por que a chave de idempotência

Redes falham, o browser reenvia, o operador clica duas vezes. Cada `POST` de autorização, sem chave, é um pedido novo ao gateway. A chave identifica **o mesmo pedido de negócio**. Na primeira vez o lab autoriza e grava. Nas seguintes devolve o que já gravou. Isso vale para sucesso **e** para falha: reenviar `tok_fail` não tenta o cartão de novo.

## Por que o retry não pode duplicar a autorização

O retry existe porque timeout e 5xx são ambíguos. Se a segunda tentativa usasse uma chave nova, ou se o gateway ignorasse a chave, o cartão poderia ser autorizado duas vezes: uma na chamada que o cliente considerou perdida, outra no retry. Por isso:

1. A aplicação reusa a `Idempotency-Key` do POST original em todas as tentativas.
2. O gateway simulado serializa por chave e, se já processou, devolve o mesmo resultado.
3. O teste de timeout afirma que o ledger do gateway tem **uma** autorização, mesmo com duas tentativas HTTP.

## Se o gateway responder depois do timeout

O timeout corta a espera do cliente HTTP. Ele **não** cancela o trabalho já aceito pelo gateway. Sequência típica neste lab:

```text
t0  cliente envia autorização (tok_slow)
t1  read-timeout estoura; cliente tenta de novo com a mesma chave
t2  gateway termina a primeira chamada e grava AUTH-…
t3  a segunda chamada pode ainda estourar o timeout, ou ler o resultado já gravado
t4  se as tentativas esgotaram: transação local FAILED / GATEWAY_TIMEOUT
    gateway pode estar AUTHORIZED
```

Essa divergência é intencional no passo 1. Conciliar “eu marquei falha, o adquirente autorizou” entra no [`passo-02-consistencia.md`](passo-02-consistencia.md). O que o passo 1 garante: o retry **não** cria uma segunda autorização.

## Alternativas descartadas

| Alternativa | Por que não |
| --- | --- |
| Idempotência só no cliente, gateway burro | O retry duplicaria autorização no timeout. |
| Retry infinito | Amplifica carga e esconde falha persistente. |
| Tratar timeout como `AUTHORIZED` otimista | Mentiria o estado local sem confirmação. |
| Circuit breaker já neste passo | Escopo explícito do passo seguinte. |
| Postgres neste passo | Aumenta compose obrigatório sem mudar a lição de idempotência. |

## Como inspecionar

```bash
.\mvnw.cmd spring-boot:run

curl -si -X POST http://localhost:8080/payments/authorizations ^
  -H "Content-Type: application/json" ^
  -H "Idempotency-Key: pay-1" ^
  -d "{\"amount\":199.90,\"currency\":\"BRL\",\"merchantId\":\"loja-1\",\"cardToken\":\"tok_visa\"}"

curl -s http://localhost:8080/payments/pay-1
```

## O que ficou para os próximos passos

- Captura, estorno e reconciliação: [`passo-02-consistencia.md`](passo-02-consistencia.md).
- Circuit breaker: [`passo-03-resiliencia.md`](passo-03-resiliencia.md).
- Máquina de estados da transação com API e fila: [`passo-04-maquina-de-estados.md`](passo-04-maquina-de-estados.md).
