# Passo 8 — Fila real com broker local

## O que foi feito

1. **RabbitMQ no lugar da fila em memória.** O POST `/payments/queue/...` publica o comando em `payment.commands`. Um `@RabbitListener` consome, chama o mesmo `PaymentCommandProcessor` da API e confirma a mensagem.
2. **API e fila continuam no mesmo processador.** Journal, lock por chave e máquina de estados não mudam de dono. A segunda chegada, pela API ou pelo broker, não autoriza, não captura e não estorna de novo.
3. **HTTP da fila espera o consumidor.** O Postman ainda recebe `201`/`200` com o body. Por baixo, o comando atravessou o RabbitMQ.
4. **Compose sobe o broker.** Postgres continua em `5433`. RabbitMQ fica em `5673` (AMQP) e `15673` (management), para não brigar com o `rabbitmq-lab` nas portas padrão.
5. **Testes no broker de verdade.** Testcontainers sobe RabbitMQ. Um teste publica direto na fila, sem passar pelo POST HTTP, e afirma que a duplicata não posta de novo.

## Decisões tomadas

| Decisão | Por quê |
| --- | --- |
| **RabbitMQ** | É o broker do `rabbitmq-lab`. Direct exchange + fila durável bastam para o segundo canal. |
| **Consumidor no mesmo processo** | O passo seguinte é o gateway em outro processo. Agora a lição é o broker: publish, consume, ack e redelivery possível. |
| **Esperar o resultado na request HTTP** | Os passos 4 e 7 e o roteiro manual já consultam o body da fila. Esperar o listener mantém esse contrato e ainda prova o broker. |
| **Publicação direta nos testes** | Só o POST HTTP não mostra o consumidor. Publicar em `payment.commands` e esperar o `GET` prova que a mensagem saiu da API. |
| **Idempotência continua no processador** | Redelivery ou API + fila da mesma chave encontram o journal. O broker entrega; o processador decide se processa. |

## Por que a fila em memória não bastava

No passo 4 o POST da fila processava na mesma thread. Não havia consumidor, ack nem mensagem fora do processo.

```text
POST /payments/queue/authorizations + pay-8
  → publica em payment.commands
  → listener consome → PaymentCommandProcessor
  → AUTHORIZED, ledger com 1 autorização

POST /payments/authorizations + pay-8
  → journal hit → mesmo AUTH-…
```

A ordem inversa vale igual. Publicar de novo o mesmo `AUTHORIZE:pay-8` no broker também cai no journal.

## Como inspecionar

```bash
docker compose up -d
```

Suba o gateway e, em outro terminal, a aplicação de pagamento. Os comandos estão no [README](../README.md) e em [`passo-09-gateway-separado.md`](passo-09-gateway-separado.md).

- RabbitMQ management: [http://localhost:15673](http://localhost:15673) (`guest` / `guest`)
- Fila: `payment.commands`

Roteiro Postman: [`testes-manuais.md`](testes-manuais.md).

## O que ficou para depois

- Gateway em outro processo — feito no [passo 9](passo-09-gateway-separado.md)
- Adquirente real, PCI, autenticação
