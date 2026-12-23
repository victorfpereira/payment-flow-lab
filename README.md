# Payment Flow Lab

[![CI](https://github.com/victorfpereira/payment-flow-lab/actions/workflows/ci.yml/badge.svg)](https://github.com/victorfpereira/payment-flow-lab/actions/workflows/ci.yml)

Laboratório incremental de **fluxo de pagamento** em Java 21 e Spring Boot — irmão didático dos labs [`kafka-lab`](https://github.com/victorfpereira/kafka-lab) e [`rabbitmq-lab`](https://github.com/victorfpereira/rabbitmq-lab).

Guias: [`docs/passo-01-autorizacao.md`](docs/passo-01-autorizacao.md) · [`docs/passo-02-consistencia.md`](docs/passo-02-consistencia.md) · [`docs/passo-03-resiliencia.md`](docs/passo-03-resiliencia.md) · [`docs/passo-04-maquina-de-estados.md`](docs/passo-04-maquina-de-estados.md) · [`docs/passo-05-persistencia.md`](docs/passo-05-persistencia.md) · [`docs/passo-06-falha-retentavel.md`](docs/passo-06-falha-retentavel.md) · [`docs/passo-07-concorrencia.md`](docs/passo-07-concorrencia.md) · [`docs/passo-08-fila-real.md`](docs/passo-08-fila-real.md) · [`docs/passo-09-gateway-separado.md`](docs/passo-09-gateway-separado.md) · [`docs/ponto-de-corte.md`](docs/ponto-de-corte.md) · [`docs/testes-manuais.md`](docs/testes-manuais.md).

## O que este lab demonstra

| Capacidade | Como aparece no código |
|---|---|
| Autorização REST | `POST /payments/authorizations` |
| Gateway simulado | processo próprio em `:8081`; `/internal/gateway/*` |
| Timeout na chamada | `read-timeout` no `RestClient` da aplicação |
| Retry limitado | no máximo `max-attempts` (padrão 2), só em timeout/erro transitório |
| Idempotência | header `Idempotency-Key` na autorização, captura e estorno |
| Falha do gateway | timeout, `5xx` e circuito aberto deixam `PENDING` retentável; recusa (`tok_fail`) vai para `FAILED` |
| Captura e estorno | `POST /payments/{key}/captures` e `.../refunds` |
| Falha no meio | local `CAPTURE_PENDING` / `REFUND_PENDING`; gateway pode já ter confirmado |
| Reconciliação | `POST /payments/{key}/reconcile` consulta o gateway e alinha o local |
| Circuit breaker | após N falhas o circuito abre; fallback `503` sem sucesso falso |
| Máquina de estados | API e fila entram no mesmo processador; a segunda chegada não reprocessa |
| Recuperação | `POST /payments/{key}/recover` alinha `PENDING`/`FAILED`/pendências com o gateway |
| Persistência | pagamento, journal e ledger no Postgres; restart não apaga a inconsistência |
| Falha retentável | a mesma chave pode tentar de novo depois de timeout, erro transitório ou circuito aberto |
| Concorrência | API e fila juntas, ou captura/estorno simultâneos, não postam duas vezes |
| Recuperação de posting | `recover`/`reconcile` fecham captura e estorno incertos sem segundo posting |
| Fila real | RabbitMQ `payment.commands`; o listener usa o mesmo processador da API |
| Gateway em outro processo | timeout, retry e circuit breaker na chamada de rede ao simulador |

O gateway simulado também é idempotente: a mesma autorização não gera uma segunda captura, mesmo se o cliente repetir a chamada depois de um timeout.

## Decisões (resumo)

**Por que a chave de idempotência.** Cliente, proxy ou o próprio retry podem reenviar o mesmo POST. Sem chave, cada reenvio seria uma autorização, captura ou estorno novos. A chave amarra o pedido HTTP ao resultado já persistido.

**Por que o retry não pode duplicar o posting.** Timeout não prova que o gateway falhou. A captura pode ter concluído depois que o cliente desistiu da resposta. O retry reusa a mesma chave, e o simulador recusa uma segunda captura da mesma autorização.

**Se o gateway responder depois do timeout.** A autorização local permanece `PENDING`/`GATEWAY_TIMEOUT`, enquanto o gateway pode ter autorizado. A mesma chave pode tentar de novo, ou o `recover` lê o adquirente e alinha o local. Recusa (`tok_fail`) continua `FAILED` terminal. No passo 2 a captura no timeout fica `CAPTURE_PENDING`: a autorização continua válida, mas o posting é incerto. A reconciliação lê o gateway e alinha o registro local.

**Por que reconciliar em vez de só retentar.** O retry fecha o buraco se o cliente voltar. A reconciliação fecha mesmo quando ninguém reenvia o POST: consulta o adquirente e copia `AUTHORIZED`, `CAPTURED` ou `REFUNDED`.

**Por que o circuit breaker, e por que o fallback falha.** Timeout e retry protegem uma chamada. Se o autorizador cai, cada POST novo ainda esperaria o timeout. O breaker abre depois de falhas seguidas e responde `503` na hora. O fallback **não** autoriza nem captura: sem confirmação do gateway o pagamento não pode ser marcado como sucesso. Replay de uma chave já concluída continua idempotente e não passa pelo breaker.

**Por que API e fila passam pelo mesmo processador.** A mesma operação pode chegar duas vezes, por canais diferentes. Sem journal e máquina compartilhados, a fila trataria o comando como trabalho novo. A segunda chegada devolve o resultado liquidado e o gateway não autoriza nem captura de novo. A recuperação lê o adquirente e só avança o estado local.

**Por que persistir pagamento, journal e ledger juntos.** Sem os três, o restart apaga a inconsistência em vez de permitir recuperá-la. O Postgres guarda o registro local, o comando liquidado e o que o gateway simulado já confirmou.

**Por que timeout não congela a chave.** Timeout, `5xx` e circuito aberto não são decisão do emissor. A chave fica `PENDING` e o journal não grava esse resultado. Só `AUTHORIZED` e recusa (`GATEWAY_DECLINED`) são desfecho da autorização.

**Por que o lock é pela chave do pagamento.** API e fila, captura e recover, podem chegar juntos. Sem uma trava por pagamento, duas leituras viam o mesmo estado e tentavam o posting de novo. O gateway idempotente segura o ledger; o lock segura o registro local.

**Por que a fila agora é RabbitMQ.** A fila em memória processava na thread do POST. Com o broker, o comando é publicado, um listener consome e o mesmo processador aplica journal e máquina. API e fila da mesma chave continuam autorizando, capturando ou estornando uma vez.

**Por que o gateway saiu do processo.** Timeout, retry e circuito só ensinam a chamada distribuída quando a falha atravessa a rede. O simulador escuta em `8081`; o pagamento em `8080` chama `payment.gateway.base-url`. O ledger continua no Postgres.

Detalhes: [`passo-01-autorizacao.md`](docs/passo-01-autorizacao.md), [`passo-02-consistencia.md`](docs/passo-02-consistencia.md), [`passo-03-resiliencia.md`](docs/passo-03-resiliencia.md), [`passo-04-maquina-de-estados.md`](docs/passo-04-maquina-de-estados.md), [`passo-05-persistencia.md`](docs/passo-05-persistencia.md), [`passo-06-falha-retentavel.md`](docs/passo-06-falha-retentavel.md), [`passo-07-concorrencia.md`](docs/passo-07-concorrencia.md), [`passo-08-fila-real.md`](docs/passo-08-fila-real.md), [`passo-09-gateway-separado.md`](docs/passo-09-gateway-separado.md). O teto do lab está em [`ponto-de-corte.md`](docs/ponto-de-corte.md).

## Stack

| Peça | Uso |
|------|-----|
| Java 21 / Spring Boot 4.2.0 | app de pagamento (`8080`) e gateway simulado (`8081`) |
| REST + Validation | API de autorização, captura, estorno e reconcile |
| RestClient + timeout JDK | chamada de rede ao gateway simulado |
| Circuit breaker in-process | CLOSED / OPEN / HALF_OPEN na chamada ao gateway |
| RabbitMQ | fila `payment.commands`, mesmo processador da API |
| Postgres 16 + Flyway | pagamento, journal de comandos e ledger do gateway |
| Docker Compose | Postgres em `5433`; RabbitMQ em `5673` / management `15673` |
| JUnit 5 + Mockito · JaCoCo · Testcontainers | testes unitários e de integração |
| GitHub Actions | CI JDK 21 + `./mvnw -B test` |

## Como subir

Requisitos: Java 21, Docker. Maven entra pelo wrapper.

```bash
docker compose up -d
```

Terminal 1 — gateway simulado (`8081`):

```bash
.\mvnw.cmd -DskipTests process-classes org.codehaus.mojo:exec-maven-plugin:3.5.1:java -Dexec.mainClass=br.com.eurekacode.paymentgateway.SimulatedGatewayApplication
```

Terminal 2 — aplicação de pagamento (`8080`):

```bash
.\mvnw.cmd spring-boot:run
```

No Linux/macOS: `docker compose up -d`, `./mvnw` no lugar de `.\mvnw.cmd`. Suba o gateway antes da API. Saúde do simulador: `http://localhost:8081/actuator/health`.

Os testes sobem Postgres, RabbitMQ e o processo do gateway. O Compose é para o lab local.

Roteiro Postman: [`docs/testes-manuais.md`](docs/testes-manuais.md).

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
  → circuit breaker → AUTHORIZED | FAILED (recusa) | PENDING (timeout, 5xx, circuito aberto)

POST /payments/{key}/captures + Idempotency-Key
  → CAPTURED | CAPTURE_PENDING (timeout) | AUTHORIZED (circuito aberto)

POST /payments/{key}/refunds + Idempotency-Key
  → REFUNDED | REFUND_PENDING (timeout) | CAPTURED (circuito aberto)

POST /payments/{key}/reconcile
  → lê o gateway e alinha o local

POST /payments/queue/authorizations + Idempotency-Key
  → publica em payment.commands; o listener usa o mesmo processador; duplicata não autoriza de novo

POST /payments/{key}/recover
  → recupera PENDING ou posting pendente alinhando com o gateway
```

## Testes

```bash
.\mvnw.cmd test
```

Cobre autorização, captura, estorno, reconciliação, circuit breaker, duplicata API/fila, recuperação de estado inconsistente, restart com Postgres, retry da mesma chave depois de timeout, concorrência, recuperação de posting, duplicata pelo RabbitMQ e a chamada de rede ao gateway em outra JVM. Relatório JaCoCo: `target/site/jacoco/index.html`. Docker precisa estar em execução.

Teste manual no Postman: [`docs/testes-manuais.md`](docs/testes-manuais.md).

## Passos

| Passo | Tema | Doc |
|------:|------|-----|
| 1 | Autorização + idempotência + timeout/retry | [`passo-01-autorizacao.md`](docs/passo-01-autorizacao.md) |
| 2 | Captura, estorno, split-brain e reconciliação | [`passo-02-consistencia.md`](docs/passo-02-consistencia.md) |
| 3 | Circuit breaker, timeout e fallback | [`passo-03-resiliencia.md`](docs/passo-03-resiliencia.md) |
| 4 | Máquina de estados, API + fila e recuperação | [`passo-04-maquina-de-estados.md`](docs/passo-04-maquina-de-estados.md) |
| 5 | Persistência do pagamento, journal e ledger | [`passo-05-persistencia.md`](docs/passo-05-persistencia.md) |
| 6 | Falha retentável versus recusa terminal | [`passo-06-falha-retentavel.md`](docs/passo-06-falha-retentavel.md) |
| 7 | Concorrência e recuperação de posting | [`passo-07-concorrencia.md`](docs/passo-07-concorrencia.md) |
| 8 | Fila real com broker local | [`passo-08-fila-real.md`](docs/passo-08-fila-real.md) |
| 9 | Gateway simulado em outro processo | [`passo-09-gateway-separado.md`](docs/passo-09-gateway-separado.md) |

Ponto de corte e o que ficou de fora: [`ponto-de-corte.md`](docs/ponto-de-corte.md).

## Fora de escopo (ainda consciente)

- Adquirente real, PCI, autenticação, antifraude, múltiplas moedas, alta disponibilidade
