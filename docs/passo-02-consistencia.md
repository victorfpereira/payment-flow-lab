# Passo 2 — Consistência entre autorização e posting

## O que foi feito

1. **Captura e estorno**
   - `POST /payments/{idempotencyKey}/captures` exige `Idempotency-Key` da operação de captura.
   - `POST /payments/{idempotencyKey}/refunds` exige `Idempotency-Key` do estorno.
   - Captura só sai de `AUTHORIZED` ou `CAPTURE_PENDING`. Estorno só sai de `CAPTURED` ou `REFUND_PENDING`.
   - Reenvio da captura/estorno já concluído devolve o registro local e **não** posta de novo.

2. **Gateway simulado**
   - `POST /internal/gateway/captures` e `POST /internal/gateway/refunds`.
   - `GET /internal/gateway/payments/{authorizationKey}` consulta o resultado no adquirente.
   - Uma autorização gera no máximo uma captura; uma captura gera no máximo um estorno.
   - `tok_slow_capture` atrasa a captura; `tok_slow_refund` atrasa o estorno.

3. **Falha no meio do fluxo**
   - Antes de chamar o gateway, o local grava `CAPTURE_PENDING` ou `REFUND_PENDING`.
   - Se o timeout estourar, o local permanece pendente. O gateway pode ter confirmado mesmo assim.

4. **Reconciliação**
   - `POST /payments/{idempotencyKey}/reconcile` lê o gateway e alinha o registro local: `REFUNDED`, `CAPTURED` ou `AUTHORIZED`.

5. **Testes**
   - Captura bem-sucedida, estorno bem-sucedido, falha no meio da captura, reconciliação.

## Decisões tomadas

| Decisão | Por quê |
| --- | --- |
| **Posting separado da autorização** | Autorizar reserva o limite. Capturar/estornar move o dinheiro. São efeitos diferentes e cada um precisa da própria chave. |
| **Estado pendente antes da chamada** | Se o processo cair depois do gateway e antes do update local, o `*_PENDING` mostra que o resultado é desconhecido. Sem isso o local mentiria `AUTHORIZED` ou `CAPTURED`. |
| **Timeout de posting não marca `FAILED`** | A autorização continua válida. `FAILED` apagaria o `authorizationCode` e impediria capturar depois. |
| **Gateway idempotente por pagamento, não só pela chave da operação** | Retry com a mesma chave ou com outra chave não pode capturar duas vezes o mesmo cartão. |
| **Replay local se já estiver `CAPTURED`/`REFUNDED`** | O retry do cliente nem precisa ir ao gateway quando o local já fechou o posting. |
| **Reconciliação consulta o gateway** | Depois do timeout, só o adquirente sabe se capturou. O lab não “adivinha” pelo timeout. |
| **Reconciliar também o timeout do passo 1** | `FAILED`/`GATEWAY_TIMEOUT` local com autorização no gateway volta para `AUTHORIZED`. Fecha o buraco deixado de propósito no passo 1. |
| **Sem circuit breaker neste passo** | O breaker entra no passo 3. A consistência aqui é síncrona: API + consulta. |

## Por que captura e estorno também precisam de idempotência

O cliente pode reenviar a captura porque não viu o `200`. Sem chave e sem trava no gateway, o segundo POST liquidaria de novo. O lab usa duas barreiras:

1. Local: se já está `CAPTURED` ou `REFUNDED`, devolve o registro.
2. Gateway: se aquela autorização já foi capturada, devolve o mesmo `captureId`.

O teste de captura bem-sucedida reenvia a mesma `Idempotency-Key` e afirma que o ledger continua com **uma** captura.

## Falha no meio: um lado confirma e o outro não

```text
t0  local AUTHORIZED → CAPTURE_PENDING
t1  gateway começa a captura (tok_slow_capture)
t2  read-timeout do cliente; retry também estoura
t3  local fica CAPTURE_PENDING / CAPTURE_TIMEOUT
t4  gateway conclui e grava CAP-…
```

Nesse ponto o dinheiro já foi (no simulador) e o lojista ainda vê pendente. É o split-brain clássico de pagamento: **não há transação distribuída** entre o banco local e o adquirente.

O mesmo padrão vale para o estorno (`REFUND_PENDING`).

## Reconciliação

A reconciliação não repete a captura. Ela **pergunta** ao gateway o estado daquela autorização e copia o que for mais avançado:

| Gateway | Local depois do reconcile |
| --- | --- |
| refunded | `REFUNDED` + `refundId` |
| captured | `CAPTURED` + `captureId` |
| authorized | `AUTHORIZED` + `authorizationCode` |

Por isso o teste de falha no meio espera o gateway gravar a captura e só então chama `POST .../reconcile`. Depois disso local e gateway voltam a contar a mesma história. Um retry da captura também recuperaria, porque o gateway é idempotente; a reconciliação existe para o caso em que ninguém reenvia o POST e mesmo assim o registro precisa fechar.

## Alternativas descartadas

| Alternativa | Por que não |
| --- | --- |
| Two-phase commit com o gateway | Adquirente HTTP não participa de XA. |
| Marcar captura como `FAILED` no timeout | Perderia a autorização e mentiria o efeito no cartão. |
| Confiar só no retry do cliente | Operação humana ou job precisa fechar o pendente mesmo sem retry. |
| Fila / saga / máquina completa | Passo seguinte, de propósito. |
| Circuit breaker | Fora de escopo deste passo. |

## Como inspecionar

```bash
.\mvnw.cmd spring-boot:run

curl -si -X POST http://localhost:8080/payments/authorizations ^
  -H "Content-Type: application/json" ^
  -H "Idempotency-Key: pay-2" ^
  -d "{\"amount\":199.90,\"currency\":\"BRL\",\"merchantId\":\"loja-1\",\"cardToken\":\"tok_visa\"}"

curl -si -X POST http://localhost:8080/payments/pay-2/captures ^
  -H "Idempotency-Key: cap-2"

curl -si -X POST http://localhost:8080/payments/pay-2/refunds ^
  -H "Idempotency-Key: ref-2"

# split: autoriza rápido, captura lenta
curl -si -X POST http://localhost:8080/payments/authorizations ^
  -H "Content-Type: application/json" ^
  -H "Idempotency-Key: pay-split" ^
  -d "{\"amount\":50.00,\"currency\":\"BRL\",\"merchantId\":\"loja-1\",\"cardToken\":\"tok_slow_capture\"}"

curl -si -X POST http://localhost:8080/payments/pay-split/captures ^
  -H "Idempotency-Key: cap-split"

curl -s http://localhost:8080/payments/pay-split
curl -si -X POST http://localhost:8080/payments/pay-split/reconcile
```

## O que ficou para os próximos passos

- Circuit breaker: [`passo-03-resiliencia.md`](passo-03-resiliencia.md).
- Máquina de estados da transação com API e fila: [`passo-04-maquina-de-estados.md`](passo-04-maquina-de-estados.md).
