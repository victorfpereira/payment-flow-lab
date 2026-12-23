# Ponto de corte do laboratório

Os passos 1 a 9 fecharam o recorte didático. Este documento registra o que o lab já pode afirmar, o que ainda enfraquece essa afirmação e até onde o lab foi.

Guias dos passos: [`passo-01-autorizacao.md`](passo-01-autorizacao.md) · [`passo-02-consistencia.md`](passo-02-consistencia.md) · [`passo-03-resiliencia.md`](passo-03-resiliencia.md) · [`passo-04-maquina-de-estados.md`](passo-04-maquina-de-estados.md) · [`passo-05-persistencia.md`](passo-05-persistencia.md) · [`passo-06-falha-retentavel.md`](passo-06-falha-retentavel.md) · [`passo-07-concorrencia.md`](passo-07-concorrencia.md) · [`passo-08-fila-real.md`](passo-08-fila-real.md) · [`passo-09-gateway-separado.md`](passo-09-gateway-separado.md).

## 1. O que o lab já resolve

O lab é **didático**. Ele não autoriza a mesma chave duas vezes, não trata timeout como sucesso, reconcilia captura e estorno incertos, abre o circuito sem confirmar o que o gateway não confirmou e ignora a segunda chegada da mesma operação, inclusive quando API e fila chegam juntas. Timeout, retry e circuit breaker acontecem na chamada de rede ao gateway simulado, que sobe em outro processo. Ainda **não** sustenta a afirmação de integração com adquirente real.

Essa frase é o teto atual. Os testes e o smoke reproduzem esse comportamento, inclusive depois de restart com Postgres, com a fila no RabbitMQ local e com o simulador na porta `8081`. Adquirente real, PCI, antifraude, várias moedas e alta disponibilidade ficam fora desse teto.

## 2. O que está sólido hoje

| Capacidade | Onde aparece |
| --- | --- |
| Timeout HTTP e retry limitado com a mesma chave | `RestPaymentGatewayClient`, `GatewayClientConfig`, `RestPaymentGatewayClientTest` |
| Idempotência de autorização, replay e conflito de payload | `AuthorizationService`, `PaymentAuthorizationTest`, `AuthorizationServiceTest` |
| Gateway simulado idempotente por chave e por pagamento | `SimulatedGatewayService` |
| Timeout de autorização sem segunda autorização no ledger | `PaymentAuthorizationTest.timeoutLeavesTransactionPendingWithoutDuplicatingAuthorization` |
| Retry da mesma chave depois do timeout; recusa continua terminal | `PaymentAuthorizationTest`, [`passo-06-falha-retentavel.md`](passo-06-falha-retentavel.md) |
| Captura incerta em `CAPTURE_PENDING` e reconciliação lendo o gateway | `PaymentPostingService`, `PaymentPostingTest` |
| Circuit breaker sem autorizar ou capturar no escuro; replay não passa pelo breaker | `GatewayCircuitBreaker`, `PaymentResilienceTest` |
| Máquina de estados como porta das transições | `PaymentStateMachine` |
| Segunda chegada sequencial API/fila no mesmo processador | `PaymentCommandProcessor`, `PaymentStateMachineTest` |
| Recuperação de `PENDING` quando o gateway já autorizou | `PaymentRecoveryService`, `PaymentStateMachineTest` |
| Persistência de pagamento, journal e ledger; restart sem segunda autorização/captura | Postgres + Flyway, `PaymentPersistenceRestartTest` |
| Concorrência API/fila e recuperação de captura/estorno incertos | `PaymentConcurrencyTest`, `PaymentPostingTest` |
| Fila RabbitMQ; duplicata API/broker não autoriza, captura ou estorna de novo | `PaymentCommandBroker`, `PaymentCommandListener`, `PaymentBrokerTest` |
| Gateway simulado em outro processo; timeout, retry e circuito na chamada de rede | `SimulatedGatewayApplication`, `RestPaymentGatewayClient`, `RestPaymentGatewayClientTest` |

O README e os guias dos passos descrevem as mesmas decisões: timeout ambíguo, retry com a chave original, fallback que falha, journal do comando liquidado.

## 3. Lacunas que enfraquecem essa afirmação

| Lacuna | Por que enfraquece |
| --- | --- |
| **Locks e circuit breaker em memória** | Pagamento, journal e ledger sobrevivem ao restart. Locks e CLOSED / OPEN / HALF_OPEN voltam vazios no boot. |
| **Consumidor da fila no mesmo processo** | O RabbitMQ é real. O listener ainda vive no mesmo app da API. |

Essas lacunas não apagam o que a seção 1 afirma. Elas impedem subir o teto para um adquirente real e para operação com várias instâncias.

## 4. Ponto de corte

O lab vai melhorar, nesta ordem de intenção:

1. Persistência do que precisa sobreviver a restart.
2. Falha retentável versus recusa terminal.
3. Testes de concorrência e de recuperação de posting.
4. Broker local de verdade.
5. Gateway em outro processo.

O lab **não** vai adicionar adquirente real, PCI, antifraude, múltiplas moedas nem alta disponibilidade.

**Por que este corte.** Outra pessoa precisa conseguir subir o lab, reproduzir timeout, idempotência, captura incerta, circuito aberto e a segunda chegada da mesma operação, e partir daí em direção a um processo real. Persistência, falha retentável, testes de corrida, broker local e gateway separado ensinam essa passagem. Adquirente real, PCI, antifraude, várias moedas e alta disponibilidade transformariam o laboratório em produto de pagamento, com outro contrato, outro risco e outro custo de operação.

## 5. Persistência

O passo 5 grava o que sumia no restart, para a inconsistência continuar observável depois que o processo volta. Detalhes: [`passo-05-persistencia.md`](passo-05-persistencia.md).

### O que precisa sobreviver a restart

- **Pagamento local.** `idempotencyKey`, `transactionId`, valor, moeda, `merchantId`, `cardToken`, status, `authorizationCode`, `captureId`, `refundId`, chaves de captura e estorno, `failureReason`. Sem isso, `GET`, replay e `recover` não acham o registro que o gateway pode ter confirmado.
- **Journal de comandos liquidados.** `commandId` (`AUTHORIZE:…`, `CAPTURE:…`, `REFUND:…`, `RECOVER:…`) e o resultado gravado. Sem isso, a segunda chegada depois do restart trata o comando como trabalho novo.
- **Ledger do gateway simulado.** Autorização, captura, estorno, ids e contadores por chave. Se só o lado local persistir e o ledger zerar, `recover` e `reconcile` leem um adquirente vazio e a lição de inconsistência quebra.
- **Teste de restart.** Gravar um pagamento (e, num segundo caso, uma captura `CAPTURE_PENDING` com o gateway já capturado), reiniciar o processo ou o contexto com o mesmo armazenamento, e afirmar que o registro local, o journal e o ledger continuam lá. `recover` ou `reconcile` depois do restart deve alinhar o local sem autorizar nem capturar de novo.

Postgres é o candidato já citado nos passos anteriores. Redis pode entrar como apoio; o registro de pagamento e o journal precisam de um armazenamento durável consultável pela chave.

### O que fica fora deste passo

- Distinguir falha retentável de recusa terminal. Continua o comportamento atual da chave `FAILED`; isso é o passo seguinte ao de persistência.
- Testes de concorrência e de recuperação de posting. Entram depois, sobre o estado já durável.
- Broker real (RabbitMQ/Kafka) e consumo assíncrono. A fila continua o POST em memória.
- Gateway em outro processo. O simulador segue no mesmo app; só o ledger dele passa a sobreviver junto com o pagamento.
- Adquirente real, PCI, autenticação, antifraude, múltiplas moedas, alta disponibilidade, múltiplas instâncias com lock distribuído.
- Circuit breaker persistido. O estado CLOSED / OPEN / HALF_OPEN pode voltar a CLOSED no boot; o que não pode sumir é o pagamento e o que o gateway já confirmou.

Com a persistência no lugar, o lab ainda é didático. Restart deixa de apagar a inconsistência que os passos 2 e 4 ensinaram a recuperar.

## 6. Falha retentável versus recusa terminal

O passo 6 deixa timeout, `5xx` e circuito aberto como `PENDING` retentável. Recusa do gateway continua `FAILED`. Detalhes: [`passo-06-falha-retentavel.md`](passo-06-falha-retentavel.md).

## 7. Concorrência e recuperação de posting

O passo 7 cobre chegadas simultâneas da mesma chave e recover/reconcile depois de captura ou estorno incertos. Detalhes: [`passo-07-concorrencia.md`](passo-07-concorrencia.md).

## 8. Fila real com broker local

O passo 8 troca a fila em memória por RabbitMQ. API e listener entram no mesmo processador. Detalhes: [`passo-08-fila-real.md`](passo-08-fila-real.md).

## 9. Gateway simulado em outro processo

O passo 9 tira o simulador do app de pagamento. Timeout, retry e circuit breaker passam a ser a chamada HTTP para a porta `8081`. O ledger continua no Postgres. Detalhes: [`passo-09-gateway-separado.md`](passo-09-gateway-separado.md). Os itens 1 a 5 da seção 4 já estão no código. O lab para aqui: adquirente real, PCI, antifraude, várias moedas e alta disponibilidade ficam de fora.
