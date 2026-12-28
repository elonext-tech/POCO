# ELONEXT 0.16.0 (1600): central NEXUS, voz e segurança

De 28/12/2026. **Nada aqui é homologação física.** A versão ainda não rodou no POCO; cada linha diz onde foi medida.

## O que mudou

| Área | Resultado |
|---|---|
| Central NEXUS | SDK Java e adaptador oficiais, da revisão `fdd938b`. Conta, reconexão, cancelamento, limites, cache e sincronização autorizada: [NEXUS.md](../../docs/app/NEXUS.md) |
| Voz | erro de captação, transcrição e interpretação separados; frase em outra língua pede para repetir; o que foi ouvido aparece quando o app não entende; mais fala informal e regional |
| Achados do NEXUS sobre o Android | P2 e P3 corrigidos; P1 (R8) mantido desligado, com o motivo em [SEGURANCA.md](../../docs/app/SEGURANCA.md) |
| App Check | preparado, não ligado: [APP_CHECK.md](../../docs/app/APP_CHECK.md) |
| Visual, robô 3D, permissões, pacote | iguais aos da 0.15.0 |

## Testes no computador

| Conjunto | Resultado |
|---|---|
| Núcleo, `:assistant:intelligence-core:test` | 1.072 testes, 0 falhas, 22 pulados (exigem modelos ou a central ligada; os 3 da central rodaram à parte) |
| Aplicativo, `:app:testDebugUnitTest :app:lintDebug` | 36 testes, 0 falhas; lint sem erros, 17 avisos |
| `tests/policy` e `tests/orchestration` | 29 e 43 passaram; registro válido |
| Contrato do NEXUS (`integration/poco/check.sh`) | compatível |
| Integração com o código real da central, rodando neste computador (`NexusLiveTest`) | passou: convite errado e certo, pergunta com fonte, resposta sem conexão, sincronização, segundo aparelho por código, resposta contestada, credencial recusada, cancelamento em menos de 2 s e apagar conta |
| Central publicada | respondeu: saúde e versão do contrato 1.0.0 em cerca de 0,3 s; perguntar sem credencial ou com credencial falsa dá 401. **Conta real não testada:** exige o convite do proprietário |

## Voz

As mesmas gravações humanas de ajuste da 0.15.0, no computador. O reconhecedor não mudou; mudou o que se faz com o texto. **As metas de 95% em silêncio e 90% com ruído continuam sem prova:** só o "Teste de voz" no POCO pode dar.

| Condição | 0.15.0 | 0.16.0 |
|---|---|---|
| original | 32/33 | 32/33 |
| limpo | 32/33 | 32/33 |
| mais baixo, −20 dB | 32/33 | 32/33 |
| mais baixo, −30 dB | 31/33 | 31/33 |
| ruído 20 dB abaixo da voz | 31/33 | 31/33 |
| 10 dB | 30/33 | 30/33 |
| 5 dB | 29/33 | 29/33 |
| igual à voz | 22/33 | 22/33 |

- Com ruído igual à voz, o reconhecedor às vezes escreve em outra língua ("Que horas são" → "Can you get it so?"). Antes o app respondia a isso; agora pede para repetir.
- De 94 pedidos informais escritos à mão, 11 iam para "não sei" ou para o lugar errado e agora são entendidos. São frases que eu mesmo criei, não uma medida de acerto.

## Emulador (Android 16, x86_64)

Feito com a compilação anterior à contestação e aos avisos de dúvida, que foram testados só no computador. Compilada para x86_64. A central foi o código real do NEXUS neste computador, por uma compilação de ensaio que libera HTTP só para `127.0.0.1`; a versão entregue só aceita HTTPS.

| Verificação | Resultado |
|---|---|
| Atualizar da 0.15.0 por cima | notas, tarefas, memórias, conversas, ajustes e modelos iguais antes e depois |
| Tela Pesquisa online | começa desconectada; conectar com convite funciona; a credencial gravada não aparece em texto |
| Pergunta à central | respondeu com a fonte e a licença |
| Sincronizar | enviou só notas, lista e lembretes, que eu tinha ligado; memórias e conversas ficaram no aparelho |
| Conta apagada na central | "Conexão perdida", oferta de conectar de novo e nada apagado no celular; reconectou |
| Central fora do ar | conta e hora respondidas no aparelho |
| HTTP sem criptografia na versão normal | bloqueado pelo Android, sem queda do app |
| Outro app enviando texto, com o ELONEXT fechado | mostra o texto; nada é registrado antes do toque em "Usar" |
| "oxe abre o zap", "ta quantos de bateria" | entendidos; o WhatsApp não existe no emulador |
| Roteiro automático, modo de uso real | rodou 1 minuto e devolveu o resultado; depois passei a exigir 6 leituras com jogo ou tela apagada para aprovar |
| Roteiro automático, itens NX, F9 e F10 | aprovados; o resto do roteiro não foi repetido |
| Tela inicial | abre com a área do robô 3D; a imagem não foi conferida, porque este emulador não fotografa a tela |

Não repetido no emulador nesta versão: abrir música (as frases novas foram testadas no computador) e tela bloqueada.

O emulador prova comportamento, não desempenho, e não tem a biblioteca de voz.

## Pendente no POCO X8 Pro, por ordem

| # | O que fazer | Tempo seu | Prova |
|---|---|---|---|
| 1 | Rodar `ELONEXT-Teste-Automatico-0.16.0.bat` com a tela desbloqueada | 1 min, depois sozinho | instalação por cima, dados, comandos, offline, robô, RAM, CPU, calor |
| 2 | Voz › Teste de voz: ler as 24 frases em silêncio, com ruído e a dois metros; "Compartilhar resultado" | 8 min | metas de voz, e se o erro é de ouvir ou de entender |
| 3 | Ligar a escuta contínua, rodar `ELONEXT-Medir-Uso-Real-0.16.0.bat`, jogar 8 minutos e deixar a tela apagada o resto | 15 min | escuta fora do app, jogo, bateria, calor |
| 4 | Com a tela apagada e depois bloqueada, chamar "Elonext, que horas são?" | 1 min | limite real do HyperOS |
| 5 | Pesquisa online › Conectar, com o convite; perguntar algo que o aparelho não sabe; repetir em modo avião | 3 min | central publicada e volta ao modo local |
| 6 | Lembrete com som e resposta falada interrompida por voz | 3 min | som e interrupção |

## Arquivos

| | Homologação | Release |
|---|---|---|
| Arquivo | `ELONEXT-Teste-0.16.0-debug-arm64.apk` | `ELONEXT-0.16.0-release-unsigned-arm64.apk` |
| Pacote | `tech.elonext.ai.homologacao` | `tech.elonext.ai` |
| versionCode / versionName | 1600 / 0.16.0-homologacao | 1600 / 0.16.0 |
| Tamanho | 26.405.581 bytes | 26.397.689 bytes |
| SHA-256 | `5439941ddc3b5790da3279d6d4ff7b16911be1eec2d7a96df405b031841b2d21` | `4f96ed42fa604f33b44f78be74319d6a6306ea8c8232813f7edc84a1d39d230d` |
| Certificado, SHA-256 | `05bd7cec452185f894a6ea91c7c89c3d6493083f0c911cb7ffc578ac1b999eef`, o mesmo da 0.13.2 instalada | **sem assinatura; não instala** |

A busca por segredos (gitleaks) no código e no conteúdo do release não achou nada.

### Assinar o release

A chave oficial só existe com o proprietário e não foi usada nem substituída. No computador que a tem, com o Android SDK Build Tools; as senhas são pedidas na tela:

```bash
apksigner sign --ks CAMINHO_DA_CHAVE --out ELONEXT-0.16.0-release.apk ELONEXT-0.16.0-release-unsigned-arm64.apk
```

```bash
apksigner verify --print-certs ELONEXT-0.16.0-release.apk
```

O SHA-256 do certificado precisa ser `83d622d4d5dfe863a9df56ed645c404360606044a9af91d621c85b1aa7cf79a5`. Se for outro, não instale. O APK já está alinhado; o comando foi ensaiado com a chave de teste e o resultado, apagado.

### Atualização e migração

- **Sobre a versão de teste (0.13.2 em diante):** o APK de homologação atualiza por cima, sem desinstalar.
- **Sobre o ELONEXT oficial:** só o release assinado com a chave oficial.
- **Da versão de teste para a oficial:** são pacotes diferentes e convivem. Na de teste, Memórias › Cópias › Exportar, e crie a senha; na oficial, importar o arquivo e conferir notas, lembretes e memórias. A cópia não leva o histórico de conversas, os documentos nem os lembretes já concluídos. Só depois pense em desinstalar a de teste. Os modelos de voz são baixados de novo, e a central pede para conectar outra vez.
