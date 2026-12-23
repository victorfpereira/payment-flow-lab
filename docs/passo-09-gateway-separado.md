# Passo 9 — Gateway simulado em outro processo

## O que foi feito

1. **O simulador saiu do app de pagamento.** `/internal/gateway/*` agora sobe em `SimulatedGatewayApplication`, na porta `8081`. A aplicação de pagamento continua na `8080` e chama o gateway por `payment.gateway.base-url`.
2. **Timeout, retry e circuit breaker passam pela rede.** O `RestClient` não fala mais com a própria porta. Cada tentativa é um HTTP real para o outro processo.
3. **O ledger continua no Postgres.** Os dois processos usam o mesmo banco. Restart do pagamento ou do gateway não apaga o que o simulador já confirmou.
4. **O comportamento anterior permanece.** Persistência, RabbitMQ, idempotência, falha retentável e concorrência seguem iguais do ponto de vista da API.
5. **Os testes sobem o segundo processo.** O Maven inicia o gateway em outra JVM, numa porta livre, e afirma o ledger por JDBC.

## Decisões tomadas

| Decisão | Por quê |
| --- | --- |
| **Dois `main` no mesmo módulo** | O lab precisa de processo, porta e falha independentes. Separar repositório ou módulo Maven não muda a lição. |
| **Mesmo Postgres** | O ledger já era durável. Outro banco misturaria persistência com a fronteira de processo. |
| **Tokens e atrasos no gateway** | Quem simula recusa, lentidão e indisponibilidade é o adquirente. O pagamento só conhece URL e timeouts. |
| **Reset HTTP do ledger** | O app de pagamento não tem mais o bean do simulador. Os testes limpam o ledger chamando `POST /internal/gateway/reset`. |
| **Sem adquirente real** | O passo fecha o corte: a chamada já é de rede. PCI, antifraude, várias moedas e alta disponibilidade continuam fora. |

## Por que o mesmo processo não bastava

Até o passo 8 o timeout do cliente era real, mas o `Thread.sleep`, o ledger e a API compartilhavam o JVM. Derrubar o gateway, subir as duas peças em ordens diferentes ou ver a chamada atravessar uma porta não era possível.

```text
POST /payments/authorizations + pay-9
  → pagamento :8080
  → HTTP POST :8081/internal/gateway/authorizations
  → ledger no Postgres
  → AUTHORIZED

timeout / 5xx / circuito
  → a falha acontece nessa chamada de rede
  → local fica PENDING; a mesma chave pode tentar de novo
```

Se o gateway não estiver no ar, a autorização falha com erro de comunicação. O pagamento não volta a simular o adquirente dentro do próprio processo.

## Como subir

Requisitos: Java 21, Docker. Maven pelo wrapper. Use dois terminais depois do Compose.

```bash
docker compose up -d
```

Terminal 1 — gateway simulado:

```bash
.\mvnw.cmd -DskipTests process-classes org.codehaus.mojo:exec-maven-plugin:3.5.1:java -Dexec.mainClass=br.com.eurekacode.paymentgateway.SimulatedGatewayApplication
```

Terminal 2 — aplicação de pagamento:

```bash
.\mvnw.cmd spring-boot:run
```

No Linux/macOS, troque `.\mvnw.cmd` por `./mvnw`.

- API de pagamento: [http://localhost:8080](http://localhost:8080)
- Gateway simulado: [http://localhost:8081](http://localhost:8081)
- Saúde do gateway: [http://localhost:8081/actuator/health](http://localhost:8081/actuator/health)

Espere o gateway ficar `UP` antes de chamar a API. O Flyway aplica o schema em qualquer um dos dois boots.

Roteiro Postman: [`testes-manuais.md`](testes-manuais.md).

## O que ficou para depois

- Adquirente real, PCI, autenticação, antifraude, múltiplas moedas, alta disponibilidade
