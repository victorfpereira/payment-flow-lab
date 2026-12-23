# Payment Flow Lab

[![CI](https://github.com/victorfpereira/payment-flow-lab/actions/workflows/ci.yml/badge.svg)](https://github.com/victorfpereira/payment-flow-lab/actions/workflows/ci.yml)

Laboratório incremental de **fluxo de pagamento** em Java 21 e Spring Boot — irmão didático dos labs [`kafka-lab`](https://github.com/victorfpereira/kafka-lab) e [`rabbitmq-lab`](https://github.com/victorfpereira/rabbitmq-lab).

Guia: [`docs/passo-01-autorizacao.md`](docs/passo-01-autorizacao.md).

## O que este lab demonstra

| Capacidade | Como aparece no código |
|---|---|
| Autorização REST | `POST /payments/authorizations` |
| Gateway simulado | `POST /internal/gateway/authorizations` (mesmo processo) |
| Timeout na chamada | `read-timeout` no `RestClient` da aplicação |
| Retry limitado | no máximo `max-attempts` (padrão 2), só em timeout/erro transitório |
| Idempotência | header `Idempotency-Key`; o mesmo pedido devolve a resposta gravada |
| Falha do gateway | autorização vai para `FAILED` |

O gateway simulado também é idempotente: a mesma chave não gera uma segunda autorização, mesmo se o cliente repetir a chamada depois de um timeout.

## Decisões (resumo)

**Por que a chave de idempotência.** Cliente, proxy ou o próprio retry podem reenviar o mesmo POST. Sem chave, cada reenvio seria uma autorização nova. A chave amarra o pedido HTTP ao resultado já persistido.

**Por que o retry não pode duplicar a autorização.** Timeout não prova que o gateway falhou. A autorização pode ter concluído depois que o cliente desistiu da resposta. O retry reusa a mesma chave, e o simulador recusa uma segunda autorização da mesma chave.

**Se o gateway responder depois do timeout.** A autorização local vai para `FAILED`/`GATEWAY_TIMEOUT`, enquanto o gateway pode ter autorizado. Essa divergência é visível de propósito. O passo 1 garante que o retry não cria uma segunda autorização.

Detalhes: [`docs/passo-01-autorizacao.md`](docs/passo-01-autorizacao.md).

## Stack

| Peça | Uso |
|------|-----|
| Java 21 / Spring Boot 4.2.0 | app única |
| REST + Validation | API de autorização |
| RestClient + timeout JDK | chamada ao gateway simulado |
| Memória (`ConcurrentHashMap`) | transação + ledger do gateway |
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

# reenvio da mesma chave: 200 e o mesmo authorizationCode
curl -si -X POST http://localhost:8080/payments/authorizations \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: pay-1" \
  -d "{\"amount\":199.90,\"currency\":\"BRL\",\"merchantId\":\"loja-1\",\"cardToken\":\"tok_visa\"}"

curl -s http://localhost:8080/payments/pay-1
curl -s http://localhost:8080/actuator/health
```

Tokens do simulador: `tok_visa` (aprova), `tok_fail` (recusa), `tok_slow` (autorização lenta).

## Fluxo principal

```text
POST /payments/authorizations + Idempotency-Key
  → AUTHORIZED | FAILED
```

## Testes

```bash
.\mvnw.cmd test
```

Cobre autorização (feliz, timeout, duplicata, falha). Relatório JaCoCo: `target/site/jacoco/index.html`.

## Passos

| Passo | Tema | Doc |
|------:|------|-----|
| 1 | Autorização + idempotência + timeout/retry | [`passo-01-autorizacao.md`](docs/passo-01-autorizacao.md) |

## Fora de escopo (ainda consciente)

- Captura, estorno e reconciliação
- Circuit breaker
- Máquina de estados da transação com API + fila
- Persistência Postgres / Redis
- Gateway real, PCI, autenticação
