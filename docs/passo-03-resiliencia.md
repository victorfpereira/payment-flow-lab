# Passo 3 — Resiliência quando o autorizador está lento ou fora

## O que foi feito

1. **Circuit breaker** em volta de toda chamada ao gateway: autorização, captura, estorno e consulta da reconciliação.
2. **Timeout e retry** do passo 1 continuam. O breaker conta a operação inteira (depois do retry), não cada tentativa HTTP.
3. **Fallback controlado**
   - Circuito aberto: a API responde `503` com `GATEWAY_CIRCUIT_OPEN`.
   - Autorização fica `FAILED`. Não há `authorizationCode`.
   - Captura/estorno voltam ao estado anterior (`AUTHORIZED` / `CAPTURED`). Não marcam `CAPTURED`/`REFUNDED`.
   - Replay idempotente **não** passa pelo breaker: a resposta já gravada continua sendo devolvida.
4. **Simulador:** `tok_down` faz o gateway responder `503` sem gravar autorização.
5. **Testes:** circuito aberto, recuperação (`HALF_OPEN` → `CLOSED`) e idempotência com retry + breaker.

## Decisões tomadas

| Decisão | Por quê |
| --- | --- |
| **Breaker próprio, curto** | O lab precisa mostrar CLOSED / OPEN / HALF_OPEN sem esconder a regra numa biblioteca. Três falhas seguidas abrem; depois de `wait-duration` entra uma sonda. |
| **Timeout permanece** | Breaker não substitui timeout. Sem timeout, uma chamada lenta prende a thread e o breaker nem vê a falha a tempo. |
| **Retry por dentro do breaker** | As duas tentativas da mesma operação contam como **uma** falha. Senão o timeout do passo 1 abriria o circuito cedo demais. |
| **Recusa do cartão não abre o circuito** | `tok_fail` é resposta de negócio. Indisponibilidade é timeout, 5xx ou circuito aberto. |
| **Fallback nunca é sucesso otimista** | Circuito aberto significa “não falei com o gateway”. Autorizar ou capturar no escuro cobraria o cliente sem confirmação. |
| **Captura com circuito aberto volta para `AUTHORIZED`** | Diferente do timeout: aqui o gateway **não** foi chamado. `CAPTURE_PENDING` mentiria incerteza. |
| **Idempotência antes do breaker** | Reenviar a mesma `Idempotency-Key` de um pagamento já concluído não pode falhar só porque o circuito abriu depois. |
| **Consulta da reconciliação também passa no breaker** | Se o gateway está fora, reconciliar não inventa estado. |

## Por que o circuit breaker

Timeout + retry protegem **uma** chamada. Se o autorizador cai, cada novo POST ainda espera o timeout, tenta de novo e prende threads. O breaker corta esse ciclo: depois de N falhas, as próximas operações falham na hora, sem ir à rede. Quando a janela passa, uma sonda verifica se o gateway voltou.

## Fallback controlado

```text
CLOSED  → chama o gateway (com timeout/retry)
OPEN    → 503 imediato, sem HTTP ao gateway
HALF_OPEN → uma sonda; sucesso fecha, falha reabre
```

O fallback **não**:
- devolve `AUTHORIZED` sem código do gateway
- incrementa captura/estorno
- reprocessa um pagamento já gravado

O fallback **sim**:
- diz que o gateway não confirmou (`GATEWAY_CIRCUIT_OPEN`)
- deixa o registro local coerente com o que realmente aconteceu (nada, neste caso)

## Retry + breaker + idempotência

1. `POST` com `pay-1` autoriza e grava.
2. Outras chaves com `tok_down` abrem o circuito.
3. Reenvio de `pay-1` devolve o mesmo `AUTH-…` **sem** passar pelo breaker.
4. Uma chave nova com circuito aberto falha com `503` e o ledger continua sem essa autorização.

O retry interno continua reusando a mesma chave no gateway. O breaker não cria uma segunda autorização; ele só impede a chamada quando o circuito está aberto.

## Recuperação

Com o circuito aberto, espera `payment.circuit.wait-duration`. O estado vai a `HALF_OPEN`. O próximo `tok_visa` é a sonda: se o gateway responder, o circuito fecha e o fluxo normal volta.

## Alternativas descartadas

| Alternativa | Por que não |
| --- | --- |
| Fallback que autoriza localmente | Mentiria confirmação do emissor. |
| Contar cada retry como falha do breaker | O passo 1 já retenta timeout; o circuito abriria no primeiro POST lento. |
| Abrir o circuito em recusa (`tok_fail`) | Recusa não é indisponibilidade. |
| Resilience4j neste passo | Escondería a máquina CLOSED/OPEN/HALF_OPEN que o lab quer mostrar. |
| Fila / máquina de estados | Fora de escopo. |

## Como inspecionar

```bash
.\mvnw.cmd spring-boot:run

# três falhas abrem o circuito (padrão)
curl -si -X POST http://localhost:8080/payments/authorizations ^
  -H "Content-Type: application/json" ^
  -H "Idempotency-Key: down-1" ^
  -d "{\"amount\":10.00,\"currency\":\"BRL\",\"merchantId\":\"loja-1\",\"cardToken\":\"tok_down\"}"

# repetir com down-2 e down-3

# próxima autorização falha rápido com 503
curl -si -X POST http://localhost:8080/payments/authorizations ^
  -H "Content-Type: application/json" ^
  -H "Idempotency-Key: pay-open" ^
  -d "{\"amount\":10.00,\"currency\":\"BRL\",\"merchantId\":\"loja-1\",\"cardToken\":\"tok_visa\"}"
```

Config: `payment.circuit.failure-threshold` (padrão 3) e `payment.circuit.wait-duration` (padrão 5s).

## O que ficou para o próximo passo

- Máquina de estados da transação com API e fila: [`passo-04-maquina-de-estados.md`](passo-04-maquina-de-estados.md).
