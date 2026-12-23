# Passo 5 — Persistência do pagamento, journal e ledger

## O que foi feito

1. **Postgres** guarda o que o restart não pode apagar: pagamento local, journal de comandos liquidados e ledger do gateway simulado.
2. **Flyway** aplica `V1__payment_persistence.sql` no boot. As tabelas são `payment_transaction`, `processed_command` e `gateway_ledger`.
3. **Docker Compose** sobe o Postgres local na porta `5433`. A aplicação continua um processo só; o gateway simulado segue no mesmo app, agora com ledger durável.
4. **Teste de restart:** um pagamento autorizado e uma captura `CAPTURE_PENDING` com o gateway já capturado sobrevivem ao fechamento do contexto. Depois do restart, `recover` ou `reconcile` alinham o local sem autorizar nem capturar de novo.
5. **Testes anteriores** passam a usar o mesmo Postgres via Testcontainers. O store em memória permanece só no teste unitário do `AuthorizationService`.

## Decisões tomadas

| Decisão | Por quê |
| --- | --- |
| **Postgres, não Redis, como registro** | O pagamento e o journal precisam ser consultados pela chave depois do restart. Redis poderia acelerar; não substitui o registro durável. |
| **JDBC + Flyway, sem JPA** | O domínio já existe em `PaymentTransaction` e nos stores. JDBC grava o mesmo objeto sem duplicar o modelo. |
| **Ledger do simulador também persiste** | Se só o lado local sobreviver e o ledger zerar, `recover` e `reconcile` leem um adquirente vazio. |
| **Journal grava o resultado liquidado** | Depois do restart a segunda chegada da mesma operação precisa devolver o mesmo corpo, sem ir de novo ao gateway. |
| **Circuit breaker continua em memória** | CLOSED / OPEN / HALF_OPEN é saúde do processo. O que não pode sumir é o pagamento e o que o gateway já confirmou. |
| **Testcontainers nos testes** | O restart precisa de um armazenamento real. H2 em memória não prova o mesmo contrato do Postgres. |
| **Fila e gateway no mesmo processo** | Broker real e gateway separado são passos seguintes, de propósito. |

## Por que persistir os três lados

Os passos 2 e 4 ensinaram a recuperar inconsistência enquanto o processo vive. Sem persistência, o restart apaga local, journal e ledger juntos: a inconsistência some, em vez de ser recuperada.

```text
t0  autoriza pay-5 → AUTHORIZED, journal AUTHORIZE:pay-5, ledger com 1 autorização
t1  processo cai
t2  processo sobe e lê o Postgres
t3  GET /payments/pay-5 ainda devolve AUTH-…
t4  recover ou replay não geram segunda autorização
```

O segundo caso é o split-brain da captura:

```text
t0  captura lenta → local CAPTURE_PENDING; gateway grava CAP-…
t1  restart
t2  local ainda CAPTURE_PENDING; ledger ainda com 1 captura
t3  reconcile lê o gateway persistido e fecha CAPTURED
t4  o ledger continua com 1 captura
```

## O que sobrevive a restart

| Peça | Tabela | Chave |
| --- | --- | --- |
| Pagamento local | `payment_transaction` | `idempotency_key` |
| Journal liquidado | `processed_command` | `command_id` (`AUTHORIZE:…`, `CAPTURE:…`, …) |
| Ledger do gateway | `gateway_ledger` | `authorization_key` |

Locks em memória e o estado do circuit breaker voltam vazios no boot. Isso é aceitável neste passo.

## Como inspecionar

```bash
docker compose up -d
.\mvnw.cmd spring-boot:run

curl -si -X POST http://localhost:8080/payments/authorizations ^
  -H "Content-Type: application/json" ^
  -H "Idempotency-Key: pay-5" ^
  -d "{\"amount\":199.90,\"currency\":\"BRL\",\"merchantId\":\"loja-1\",\"cardToken\":\"tok_visa\"}"
```

Pare a aplicação, suba de novo e consulte:

```bash
curl -s http://localhost:8080/payments/pay-5
```

O `AUTH-…` continua o mesmo. O Postgres do Compose usa volume `paymentlab-pgdata`.

Testes: `.\mvnw.cmd test` (precisa de Docker para o Testcontainers).

## O que ficou para depois

- Falha retentável versus recusa terminal: [`passo-06-falha-retentavel.md`](passo-06-falha-retentavel.md)
- Testes de concorrência e de recuperação de posting
- Fila real (RabbitMQ/Kafka)
- Gateway em outro processo
- Adquirente real, PCI, autenticação
