# Passo 4 — Máquina de estados da transação

## O que foi feito

1. **Máquina de estados** (`PaymentStateMachine`) passa a ser a única porta das transições: `PENDING` → `AUTHORIZED`/`FAILED`, captura, estorno e recuperação.
2. **Dois canais, um processador.** A mesma operação pode chegar por `POST /payments/...` (API) ou por `POST /payments/queue/...` (fila em memória). Os dois caminhos entram em `PaymentCommandProcessor`.
3. **Segunda chegada não processa de novo.** O comando liquidado (`AUTHORIZE:chave`, `CAPTURE:pagamento:chave`, …) fica no journal. API depois da fila, ou fila depois da API, devolve o resultado gravado e o ledger do gateway não incrementa.
4. **Recuperação de estado inconsistente.** `POST /payments/{key}/recover` (e o equivalente na fila) lê o gateway e só avança o local: `PENDING` ou `FAILED` com autorização no adquirente vira `AUTHORIZED`; captura/estorno confirmados no gateway fecham `CAPTURE_PENDING` / `REFUND_PENDING`.
5. **Testes:** duplicata API→fila e fila→API, captura duplicada pelos dois canais, recuperação de `PENDING` e de timeout com autorização já feita no gateway.

## Decisões tomadas

| Decisão | Por quê |
| --- | --- |
| **Um processador para API e fila** | Se cada canal tivesse a própria regra, a segunda chegada poderia autorizar de novo. O journal e a máquina são compartilhados. |
| **Fila em memória, no mesmo processo** | O lab precisa mostrar o segundo canal sem subir RabbitMQ. O contrato é o da mensagem: tipo, chave e payload. |
| **Journal só de comando liquidado** | `CAPTURE_PENDING` ainda é incerto. Guardar esse resultado impediria o retry de terminar a captura. |
| **Idempotência da chave continua valendo** | O journal é a primeira barreira entre canais. O store da transação e o ledger do gateway continuam sendo a segunda e a terceira. |
| **Recuperação só avança** | A máquina não volta `CAPTURED` para `AUTHORIZED`. Copia do gateway o estado mais avançado que o local ainda não tem. |
| **Reconcile do passo 2 permanece** | `POST .../reconcile` continua existindo. `recover` é o mesmo alinhamento, agora também para `PENDING` e passando pelo processador/fila. |
| **Passos 1 a 3 intactos** | Timeout, retry, circuit breaker e idempotência da API seguem iguais. A fila não abre um atalho em volta do breaker. |

## Por que a mesma operação chega por dois canais

No fluxo real o cliente chama a API. Um worker, um webhook ou um reprocessamento pode publicar o mesmo comando na fila. Sem chave de comando, a fila trataria isso como trabalho novo: segunda autorização, segunda captura.

```text
API  POST /payments/authorizations + pay-1
  → processador → AUTHORIZED

Fila POST /payments/queue/authorizations + pay-1
  → journal hit → mesmo AUTH-…, gateway continua com 1 autorização
```

A ordem inversa vale igual: a fila processa primeiro; a API só devolve o que já foi feito.

## Máquina de estados

```text
PENDING → AUTHORIZED | FAILED
AUTHORIZED → CAPTURE_PENDING → CAPTURED
CAPTURED → REFUND_PENDING → REFUNDED

CAPTURE_PENDING → AUTHORIZED     (circuito aberto: o gateway não foi chamado)
REFUND_PENDING  → CAPTURED
FAILED / PENDING → AUTHORIZED    (recuperação: o gateway já tinha autorizado)
AUTHORIZED / CAPTURE_PENDING → CAPTURED
CAPTURED / REFUND_PENDING → REFUNDED
```

Transição ilegal não é aplicada. Captura continua exigindo `AUTHORIZED` ou `CAPTURE_PENDING`.

## Recuperar estado inconsistente

Dois buracos típicos:

1. O local ficou `PENDING` (caiu depois de gravar, antes de atualizar) e o gateway já autorizou.
2. O passo 1 marcou `FAILED`/`GATEWAY_TIMEOUT` e o gateway autorizou depois.

A recuperação **não** chama autorização de novo. Pergunta ao gateway e a máquina avança o local. A segunda recuperação, pela API ou pela fila, não mexe no ledger.

## Alternativas descartadas

| Alternativa | Por que não |
| --- | --- |
| Fila processar com outro serviço | Duplicaria a regra e abriria corrida entre API e worker. |
| Reprocessar sempre e confiar só no gateway | Funciona no simulador idempotente; o lab ainda precisa mostrar o journal do comando. |
| RabbitMQ neste passo | Infra extra sem mudar a lição da máquina + segunda chegada. |
| Recuperação que autoriza de novo | Poderia divergir se o journal do gateway falhasse; recuperar lê o que já existe. |

## Como inspecionar

```bash
.\mvnw.cmd spring-boot:run

curl -si -X POST http://localhost:8080/payments/authorizations ^
  -H "Content-Type: application/json" ^
  -H "Idempotency-Key: pay-4" ^
  -d "{\"amount\":199.90,\"currency\":\"BRL\",\"merchantId\":\"loja-1\",\"cardToken\":\"tok_visa\"}"

# mesma operação pela fila: 200 e o mesmo authorizationCode
curl -si -X POST http://localhost:8080/payments/queue/authorizations ^
  -H "Content-Type: application/json" ^
  -H "Idempotency-Key: pay-4" ^
  -d "{\"amount\":199.90,\"currency\":\"BRL\",\"merchantId\":\"loja-1\",\"cardToken\":\"tok_visa\"}"

# timeout do passo 1, depois recuperação
curl -si -X POST http://localhost:8080/payments/authorizations ^
  -H "Content-Type: application/json" ^
  -H "Idempotency-Key: pay-rec-4" ^
  -d "{\"amount\":50.00,\"currency\":\"BRL\",\"merchantId\":\"loja-1\",\"cardToken\":\"tok_slow\"}"

curl -si -X POST http://localhost:8080/payments/pay-rec-4/recover
```

## O que ficou para depois

- Persistência: [`passo-05-persistencia.md`](passo-05-persistencia.md)
- Fila real: [`passo-08-fila-real.md`](passo-08-fila-real.md)
- Gateway real, PCI, autenticação
