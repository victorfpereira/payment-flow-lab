# Payment Flow Lab

[![CI](https://github.com/victorfpereira/payment-flow-lab/actions/workflows/ci.yml/badge.svg)](https://github.com/victorfpereira/payment-flow-lab/actions/workflows/ci.yml)

Laboratório incremental de **fluxo de pagamento** em Java 21 e Spring Boot — irmão didático dos labs [`kafka-lab`](https://github.com/victorfpereira/kafka-lab) e [`rabbitmq-lab`](https://github.com/victorfpereira/rabbitmq-lab).

Guias: [`docs/passo-01-autorizacao.md`](docs/passo-01-autorizacao.md) · [`docs/passo-02-consistencia.md`](docs/passo-02-consistencia.md) · [`docs/passo-03-resiliencia.md`](docs/passo-03-resiliencia.md) · [`docs/passo-04-maquina-de-estados.md`](docs/passo-04-maquina-de-estados.md) · [`docs/ponto-de-corte.md`](docs/ponto-de-corte.md).

## O que este lab demonstra

| Capacidade | Como aparece no código |
|---|---|
| Autorização REST | `POST /payments/authorizations` |
| Gateway simulado | `/internal/gateway/*` (mesmo processo) |
| Timeout na chamada | `read-timeout` no `RestClient` da aplicação |
| Retry limitado | no máximo `max-attempts` (padrão 2), só em timeout/erro transitório |
| Idempotência | header `Idempotency-Key` na autorização, captura e estorno |
| Falha do gateway | autorização vai para `FAILED` |
| Captura e estorno | `POST /payments/{key}/captures` e `.../refunds` |
| Falha no meio | local `CAPTURE_PENDING` / `REFUND_PENDING`; gateway pode já ter confirmado |
| Reconciliação | `POST /payments/{key}/reconcile` consulta o gateway e alinha o local |
| Circuit breaker | após N falhas o circuito abre; fallback `503` sem sucesso falso |
| Máquina de estados | API e fila entram no mesmo processador; a segunda chegada não reprocessa |
| Recuperação | `POST /payments/{key}/recover` alinha `PENDING`/`FAILED`/pendências com o gateway |

O gateway simulado também é idempotente: a mesma autorização não gera uma segunda captura, mesmo se o cliente repetir a chamada depois de um timeout.

## Decisões (resumo)

**Por que a chave de idempotência.** Cliente, proxy ou o próprio retry podem reenviar o mesmo POST. Sem chave, cada reenvio seria uma autorização, captura ou estorno novos. A chave amarra o pedido HTTP ao resultado já persistido.

**Por que o retry não pode duplicar o posting.** Timeout não prova que o gateway falhou. A captura pode ter concluído depois que o cliente desistiu da resposta. O retry reusa a mesma chave, e o simulador recusa uma segunda captura da mesma autorização.

**Se o gateway responder depois do timeout.** No passo 1 a autorização local ia para `FAILED`/`GATEWAY_TIMEOUT`, enquanto o gateway podia ter autorizado. No passo 2 a captura no timeout fica `CAPTURE_PENDING`: a autorização continua válida, mas o posting é incerto. A reconciliação lê o gateway e alinha o registro local.

**Por que reconciliar em vez de só retentar.** O retry fecha o buraco se o cliente voltar. A reconciliação fecha mesmo quando ninguém reenvia o POST: consulta o adquirente e copia `AUTHORIZED`, `CAPTURED` ou `REFUNDED`.

**Por que o circuit breaker, e por que o fallback falha.** Timeout e retry protegem uma chamada. Se o autorizador cai, cada POST novo ainda esperaria o timeout. O breaker abre depois de falhas seguidas e responde `503` na hora. O fallback **não** autoriza nem captura: sem confirmação do gateway o pagamento não pode ser marcado como sucesso. Replay de uma chave já concluída continua idempotente e não passa pelo breaker.

**Por que API e fila passam pelo mesmo processador.** A mesma operação pode chegar duas vezes, por canais diferentes. Sem journal e máquina compartilhados, a fila trataria o comando como trabalho novo. A segunda chegada devolve o resultado liquidado e o gateway não autoriza nem captura de novo. A recuperação lê o adquirente e só avança o estado local.

Detalhes: [`passo-01-autorizacao.md`](docs/passo-01-autorizacao.md), [`passo-02-consistencia.md`](docs/passo-02-consistencia.md), [`passo-03-resiliencia.md`](docs/passo-03-resiliencia.md), [`passo-04-maquina-de-estados.md`](docs/passo-04-maquina-de-estados.md). O teto atual e o próximo passo estão em [`ponto-de-corte.md`](docs/ponto-de-corte.md).

## Stack

| Peça | Uso |
|------|-----|
| Java 21 / Spring Boot 4.2.0 | app única |
| REST + Validation | API de autorização, captura, estorno e reconcile |
| RestClient + timeout JDK | chamada ao gateway simulado |
| Circuit breaker in-process | CLOSED / OPEN / HALF_OPEN na chamada ao gateway |
| Fila em memória | mesmo comando da API, segundo canal |
| Memória (`ConcurrentHashMap`) | transação + ledger do gateway + journal de comandos |
| JUnit 5 + Mockito · JaCoCo | testes unitários e de integração |
| GitHub Actions | CI JDK 21 + `./mvnw -B test` |

## Como subir

Requisitos: Java 21. Maven entra pelo wrapper.

```bash
.\mvnw.cmd test
.\mvnw.cmd spring-boot:run
```

No Linux/macOS: `./mvnw test` e `./mvnw spring-boot:run`.

## Smoke

```bash
curl -si -X POST http://localhost:8080/payments/authorizations \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: pay-1" \
  -d "{\"amount\":199.90,\"currency\":\"BRL\",\"merchantId\":\"loja-1\",\"cardToken\":\"tok_visa\"}"

curl -si -X POST http://localhost:8080/payments/pay-1/captures \
  -H "Idempotency-Key: cap-1"

curl -si -X POST http://localhost:8080/payments/pay-1/refunds \
  -H "Idempotency-Key: ref-1"

# três tok_down abrem o circuito; o próximo POST falha rápido com 503
curl -si -X POST http://localhost:8080/payments/authorizations \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: down-1" \
  -d "{\"amount\":10.00,\"currency\":\"BRL\",\"merchantId\":\"loja-1\",\"cardToken\":\"tok_down\"}"

# mesma autorização pela fila: 200 e o mesmo authorizationCode
curl -si -X POST http://localhost:8080/payments/queue/authorizations \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: pay-1" \
  -d "{\"amount\":199.90,\"currency\":\"BRL\",\"merchantId\":\"loja-1\",\"cardToken\":\"tok_visa\"}"

curl -si -X POST http://localhost:8080/payments/pay-1/recover

curl -s http://localhost:8080/actuator/health
```

Tokens do simulador: `tok_visa` (aprova), `tok_fail` (recusa), `tok_slow` (autorização lenta), `tok_slow_capture` (captura lenta), `tok_slow_refund` (estorno lento), `tok_down` (gateway indisponível).

## Fluxo principal

```text
POST /payments/authorizations + Idempotency-Key
  → circuit breaker → AUTHORIZED | FAILED

POST /payments/{key}/captures + Idempotency-Key
  → CAPTURED | CAPTURE_PENDING (timeout) | AUTHORIZED (circuito aberto)

POST /payments/{key}/refunds + Idempotency-Key
  → REFUNDED | REFUND_PENDING (timeout) | CAPTURED (circuito aberto)

POST /payments/{key}/reconcile
  → lê o gateway e alinha o local

POST /payments/queue/authorizations + Idempotency-Key
  → mesmo processador da API; duplicata não autoriza de novo

POST /payments/{key}/recover
  → recupera PENDING, FAILED por timeout ou posting pendente
```

## Testes

```bash
.\mvnw.cmd test
```

Cobre autorização, captura, estorno, reconciliação, circuit breaker, duplicata API/fila e recuperação de estado inconsistente. Relatório JaCoCo: `target/site/jacoco/index.html`.

## Passos

| Passo | Tema | Doc |
|------:|------|-----|
| 1 | Autorização + idempotência + timeout/retry | [`passo-01-autorizacao.md`](docs/passo-01-autorizacao.md) |
| 2 | Captura, estorno, split-brain e reconciliação | [`passo-02-consistencia.md`](docs/passo-02-consistencia.md) |
| 3 | Circuit breaker, timeout e fallback | [`passo-03-resiliencia.md`](docs/passo-03-resiliencia.md) |
| 4 | Máquina de estados, API + fila e recuperação | [`passo-04-maquina-de-estados.md`](docs/passo-04-maquina-de-estados.md) |

Ponto de corte, lacunas e próximo passo (persistência): [`ponto-de-corte.md`](docs/ponto-de-corte.md).

## Fora de escopo (ainda consciente)

- Persistência Postgres / Redis — próximo passo, descrito em [`ponto-de-corte.md`](docs/ponto-de-corte.md)
- Fila real (RabbitMQ/Kafka)
- Gateway em outro processo
- Adquirente real, PCI, autenticação, antifraude, múltiplas moedas, alta disponibilidade
