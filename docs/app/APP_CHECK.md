# App Check com Play Integrity

**Situação: preparado, não ligado.** O APK não tem biblioteca do Firebase nem do Google Play Services, e a central apenas mede. Nada bloqueia o aplicativo.

## Por que ainda não está no APK

1. Faltam dados que só o proprietário tem: o aplicativo Android cadastrado no projeto Firebase, com o certificado de assinatura.
2. O SDK do NEXUS não tem onde colocar a prova, e a regra é copiá-lo sem mexer. A mudança proposta está em [`nexus-sdk-app-check.patch`](app-check/nexus-sdk-app-check.patch), para ser aplicada **no repositório do NEXUS**: um método opcional, que envia `X-Firebase-AppCheck` só no cadastro e nas perguntas.
3. Uma regra em `tests/policy` impede biblioteca do Firebase no APK. Mudá-la é decisão do proprietário.

O conector do aplicativo também está pronto: [`AppProof.java`](app-check/AppProof.java). Sem Play Services, sem rede ou sem a prova, devolve vazio e o app segue normalmente.

Verificado no computador: o conector compila com `firebase-appcheck-playintegrity` 20.1.1; o SDK com a mudança cadastrou e perguntou na central local, pedindo a prova só nesses dois casos. **Nenhuma prova real foi emitida.**

## Configuração para um app instalado fora da Google Play

| Opção no Firebase › App Check › Play Integrity | Valor | Motivo |
|---|---|---|
| `PLAY_RECOGNIZED` | **não exigir** | vem ligado de fábrica, e um APK instalado por arquivo nunca o recebe: todos seriam recusados |
| `LICENSED` | **não exigir** | só existe para quem instalou pela Play |
| Integridade do aparelho | `MEETS_DEVICE_INTEGRITY` | é a recomendada pelo Google para distribuição só fora da Play |
| Integridade básica ou forte | não usar | no Android 13 ou mais novo, quem instala fora da Play não recebe esses sinais |

Fonte: [documentação do Firebase](https://firebase.google.com/docs/app-check/android/play-integrity-provider).

## Ordem para ligar

1. Proprietário: cadastrar no Firebase `tech.elonext.ai.homologacao` (certificado de teste) e `tech.elonext.ai` (certificado oficial), com os SHA-256 de `reports/app/BUILD.md`, e aplicar a tabela acima.
2. NEXUS: aceitar a mudança do SDK. POCO: copiar a nova revisão.
3. POCO: autorizar a biblioteca, acrescentar `firebase-appcheck-playintegrity`, copiar `AppProof.java` e ligar `client.proof(...)` em `Nexus.java`. Só identificadores públicos do projeto entram no app.
4. Usar no POCO X8 Pro e olhar as contagens `ok`, `missing` e `invalid` da central.
5. Só com os aparelhos reais em `ok`, o proprietário liga a exigência no painel (`appcheck.android`). Se algo falhar, desligar lá vale na hora.

A conta gratuita cobre 10.000 verificações por dia; a biblioteca reaproveita a prova até ela vencer.
