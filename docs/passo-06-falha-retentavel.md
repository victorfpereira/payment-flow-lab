# Passo 6 — Falha retentável versus recusa terminal

## O que foi feito

1. **Timeout, erro transitório e circuito aberto** não fecham a chave como `FAILED`. A autorização permanece `PENDING`, com o motivo (`GATEWAY_TIMEOUT`, `GATEWAY_ERROR` ou `GATEWAY_CIRCUIT_OPEN`). A mesma `Idempotency-Key` pode tentar de novo.
2. **Recusa do gateway** (`tok_fail`, `GATEWAY_DECLINED`) continua terminal: `FAILED`. O replay devolve a recusa gravada e não consulta o cartão outra vez.
3. **Journal** só grava autorização liquidada: `AUTHORIZED` ou `FAILED` por recusa. `PENDING` depois de timeout não entra no journal, então o retry e o `recover` não ficam presos no resultado antigo.
4. **Depois do recover:** se o gateway já tinha autorizado, o local vira `AUTHORIZED`. Um novo POST da mesma chave devolve essa autorização, não o timeout antigo.
5. **Testes:** retry da mesma chave depois do timeout autoriza uma vez; replay de `tok_fail` continua recusado; recover seguido de replay não devolve `FAILED` velho.

## Decisões tomadas

| Decisão | Por quê |
| --- | --- |
| **Timeout não é recusa** | O gateway pode ter autorizado depois que o cliente desistiu. `FAILED` impedia o retry da mesma chave e mentia um desfecho de negócio. |
| **`PENDING` + motivo** | O GET mostra que o resultado ainda é incerto. A máquina só autoriza ou recusa a partir de `PENDING`, então o retry reusa o mesmo registro. |
| **Circuito aberto também é retentável** | O gateway nem foi chamado. Congelar `FAILED` obrigava uma chave nova para um pagamento que nunca saiu. |
| **Erro `5xx` / `tok_down` retentável** | Indisponibilidade não é decisão do emissor. A mesma chave pode voltar quando o gateway responder. |
| **Recusa continua `FAILED`** | `tok_fail` é resposta de negócio. Reenviar a chave não deve tentar o cartão de novo. |
| **Journal só do resultado terminal ou autorizado** | Guardar o timeout como liquidado faria o POST seguinte devolver o `504` antigo, mesmo depois de `recover`. |
| **Captura com circuito aberto permanece como no passo 3** | A autorização já existe. O posting volta para `AUTHORIZED` e pode ser tentado de novo. |

## Por que a mesma chave pode tentar de novo

```text
t0  POST pay-6 + tok_slow → 504, local PENDING / GATEWAY_TIMEOUT
t1  gateway conclui e grava AUTH-…
t2  POST pay-6 de novo → gateway idempotente, local AUTHORIZED, uma autorização
```

Se ninguém reenviar o POST:

```text
t2  POST /payments/pay-6/recover → lê o gateway, local AUTHORIZED
t3  POST pay-6 → 200 e o mesmo AUTH-…, não o timeout antigo
```

A recusa não segue esse caminho:

```text
POST pay-fail + tok_fail → 422, FAILED / GATEWAY_DECLINED
POST pay-fail de novo → 200, a mesma recusa
```

## O que o cliente vê

| Situação | HTTP | Status local | A mesma chave pode tentar de novo? |
| --- | --- | --- | --- |
| Aprovado | `201` | `AUTHORIZED` | replay `200` |
| Recusa | `422` | `FAILED` / `GATEWAY_DECLINED` | replay `200` da recusa |
| Timeout | `504` | `PENDING` / `GATEWAY_TIMEOUT` | sim |
| Gateway indisponível | `502` | `PENDING` / `GATEWAY_ERROR` | sim |
| Circuito aberto | `503` | `PENDING` / `GATEWAY_CIRCUIT_OPEN` | sim |

`GET /payments/{chave}` passa a devolver também o `PENDING`, para o retry e o recover terem um registro consultável.

## Como inspecionar

```bash
docker compose up -d
.\mvnw.cmd spring-boot:run
```

Timeout e retry da mesma chave:

```bash
curl -si -X POST http://localhost:8080/payments/authorizations ^
  -H "Content-Type: application/json" ^
  -H "Idempotency-Key: pay-6" ^
  -d "{\"amount\":199.90,\"currency\":\"BRL\",\"merchantId\":\"loja-1\",\"cardToken\":\"tok_slow\"}"

# espere o gateway concluir (~2s) e reenvie a mesma chave
curl -si -X POST http://localhost:8080/payments/authorizations ^
  -H "Content-Type: application/json" ^
  -H "Idempotency-Key: pay-6" ^
  -d "{\"amount\":199.90,\"currency\":\"BRL\",\"merchantId\":\"loja-1\",\"cardToken\":\"tok_slow\"}"
```

O segundo POST deve devolver `201` ou `200` com `AUTHORIZED` e o mesmo `AUTH-…` do gateway, sem segunda autorização.

Recusa terminal:

```bash
curl -si -X POST http://localhost:8080/payments/authorizations ^
  -H "Content-Type: application/json" ^
  -H "Idempotency-Key: pay-fail-6" ^
  -d "{\"amount\":50.00,\"currency\":\"BRL\",\"merchantId\":\"loja-1\",\"cardToken\":\"tok_fail\"}"
```

Reenviar `pay-fail-6` devolve a mesma recusa.

Roteiro Postman: [`testes-manuais.md`](testes-manuais.md).

## O que ficou para depois

- Concorrência e recuperação de posting: [`passo-07-concorrencia.md`](passo-07-concorrencia.md)
- Fila real: [`passo-08-fila-real.md`](passo-08-fila-real.md)
- Gateway em outro processo
- Adquirente real, PCI, autenticação
