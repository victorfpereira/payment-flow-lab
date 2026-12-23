# Passo 7 — Concorrência e recuperação de posting

## O que foi feito

1. **Chegadas simultâneas da mesma autorização.** API e fila, juntas, autorizam uma vez. O processador passa a travar pela chave do pagamento, não pelo `commandId`.
2. **Fila sem `poll` compartilhado.** O POST `/payments/queue/...` processa o comando que chegou. Duas requests concorrentes não trocam mensagens.
3. **Captura e estorno simultâneos** do mesmo pagamento não postam duas vezes. O ledger fica com uma captura e, no máximo, um estorno.
4. **Recuperação de posting incerto.** Captura `tok_slow_capture` e estorno `tok_slow_refund` deixam o local pendente com o gateway já confirmado. `recover` ou `reconcile` alinham o registro sem segundo posting.
5. **Lock de processo.** O `PaymentLockRegistry` em memória basta neste processo único. Não entra broker nem gateway separado.

## Decisões tomadas

| Decisão | Por quê |
| --- | --- |
| **Travar pela chave do pagamento** | Autorização, captura, estorno e recover do mesmo pagamento precisam da mesma fila de execução. `commandId` diferente deixava captura e recover andarem juntos. |
| **Processar o comando da request da fila** | `publish` + `poll` numa fila compartilhada podia devolver o comando da outra request. |
| **Manter o lock em memória** | O lab ainda é um processo. Lock durável entra se houver mais de uma instância. |
| **Gateway continua idempotente** | Mesmo com corrida, o simulador não captura nem estorna duas vezes o mesmo pagamento. O lock local evita estado rasgado. |
| **Estorno concorrente com captura pode esperar ou falhar o estado** | Se o estorno chegar antes da captura fechar, a resposta pode ser `409`. Não há segundo posting. Reenviar o estorno depois conclui. |

## Por que a fila precisava mudar

```text
t0  API e fila recebem pay-7 ao mesmo tempo
t1  as duas entram no processador com a mesma chave
t2  a primeira autoriza; a segunda espera o lock e faz replay
t3  ledger com 1 autorização
```

Sem o lock por pagamento, duas leituras do Postgres podiam ver `AUTHORIZED` e as duas tentarem capturar. O gateway ainda recusaria a segunda captura; o local poderia gravar dois `captureId` diferentes no papel. O lock e o ledger idempotente fecham os dois lados.

## Recuperar posting incerto

Captura:

```text
autoriza tok_slow_capture
captura → 504, local CAPTURE_PENDING
gateway grava CAP-…
recover ou reconcile → CAPTURED, ledger com 1 captura
```

Estorno (`tok_slow_refund`):

```text
autoriza, captura, estorna
estorno → 504, local REFUND_PENDING
gateway grava REF-…
recover ou reconcile → REFUNDED, ledger com 1 estorno
```

## Como inspecionar

```bash
docker compose up -d
.\mvnw.cmd spring-boot:run
```

A concorrência de verdade está nos testes automatizados (`PaymentConcurrencyTest`). No Postman, o roteiro sequencial de [`testes-manuais.md`](testes-manuais.md) cobre captura incerta, estorno lento e recover/reconcile.

## O que ficou para depois

- Fila real: [`passo-08-fila-real.md`](passo-08-fila-real.md)
- Gateway em outro processo
- Adquirente real, PCI, autenticação
