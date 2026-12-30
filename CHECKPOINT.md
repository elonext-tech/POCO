# Checkpoint do aplicativo

## Agora: MASTERKIT, no branch `claude/blissful-shannon-9m84c3` (2026-12-30), sem merge e sem APK

- **Publicado:** a 0.22.1 oficial já está em `/v1/downloads`. A 0.22.2 da `main` não foi publicada.
- **Neste branch:** resposta da NEXUS enquanto é escrita, cancelamento até a central, TITAN como única voz, pedido parado sem fala nem ação tardia, lembretes que se repetem, filtro de códigos nos avisos. Lista em `CHANGELOG.md`, 0.22.2.
- **Testes locais:** núcleo 1.298 (23 pulados) e aplicativo 210, 0 falhas; lint sem erros. Com `-PelonextRestrito=true`, variante que não é distribuída, 4 de 210 falham: são testes escritos para a versão comum, e já falhavam antes.
- **Firebase real:** o Google aceita `tech.elonext.ai` com o SHA-1 oficial e recusa outro. `tech.elonext.ai.homologacao` não está cadastrado: o login com Google não funciona no ELONEXT TESTE.
- **Falta, só em celular real:** entrar com Google na 0.22.1 e ver uma nota chegar ao site; ouvir e interromper TITAN; receber na hora um lembrete que se repete.
- **Bloqueio externo:** o Actions deste repositório continua parado por cobrança.

## Antes: 0.22.1, auditoria final e publicação

- **Aprovado pelo proprietário no celular dele:** ELONEXT TESTE 0.22.0. Não vale para outras marcas.
- **0.22.1:** Ajustes em oito categorias, Ajuda na própria tela, código morto fora, pedido de aplicativo conectado encerrado com o serviço. Aplicativo 199 testes e núcleo 1.284, 0 falhas, 23 pulados. Falta repetir as cinco versões do Android quando o Actions voltar.
- **Oficial:** o kit do Termux assina e publica o APK que vai dentro dele numa rodada só (`Assinador entregar`), com a soma fixada. A partir da 0.22 não precisa mais do APK completo em Downloads.
- **Pacotes de voz:** quem publica é a central (`pacotes-de-voz.yml` da NEXUS, ramo `pacotes-de-voz`); `versao.yml` continua pronto como reserva.
- **Relatório e notas:** privados, em ELONEXT-AI-ULTRA, `docs/OPERACAO_FINAL_2026-12-29.md`.

## Antes: 0.22.0, operação Premium 9,5

- **Branch:** `claude/beautiful-cannon-i7wcnt` (POCO). NEXUS: `main` em `920b22a`, publicada.
- **Pronto e provado, não refazer:** APK completo com os modelos do Git LFS (execução 52655853269); atualização 0.13.3 → 0.21 sem perder dados, em emulador (52644552975); Windows sem rede, no Actions (NEXUS 52644548103); central publicada, com `/v1/transcribe` e `/v1/packs`.
- **Unido neste branch:** APK leve de 46 MB; escada de reconhecimento (pacote, celular, central com permissão, teclado); detector leve de nome dentro do APK; nome gravado 3 vezes; confirmação por toque conferida onde o sim é consumido; teste guiado "Testar neste celular"; 23 provas em emulador do Android 9 ao 16 (`aparelhos.yml`, marca `[aparelhos]` no commit).
- **Detector leve, voz sintética no computador:** Elonext 100%, Jarvis 88%, Assistente 97%, IT 69%, nome gravado 93%; 0,24 disparo falso por hora. Falta medir com pessoas e no celular.
- **Revisão independente:** união e nove correções das áreas fracas aprovadas em `a2ed255`. Atualização 0.13.3, 0.17.0 e 0.20.3 → 0.22 verde (52689864351).
- **Android emulado, em `201d970` (execução 52714663051), 0 falhas:** 9 com 17 provas aprovadas; 12, 14, 15 e 16 com 19 cada. Sem prova ali: ouvir de verdade (o microfone só entrega zeros) e, no 15 e no 16, a abertura a frio (o Android religa o assistente antes). Medido sem placa de vídeo: abertura a frio de 1,3 a 1,4 s (12 e 14) e 2,5 s (9); memória de 116 a 160 MB parado e 345 a 361 MB ouvindo.
- **Corrigido em `201d970`:** o aplicativo fechava no Android 8.1 a 10 ao registrar um modelo (instrução que o SQLite desses Android não tem; `JdbcDb` dos testes agora a recusa); a cápsula ficava aberta depois da fala com o microfone mudo. Aplicativo 198 e núcleo 1.284 testes, 0 falhas, 23 pulados.
- **Windows:** PR 33 da central integrado (`7664039`); o instalador não foi publicado.
- **Auditoria independente das 17 áreas (30/12/2026):** média 7,8; nenhuma área chega a 9 sem celular, computador e conta reais. Corrigido o que era código: aviso desligado no Android não conta mais como mostrado (rotinas, versão nova, sugestões, notícias); na central (PR 36), memória cheia aceita editar e apagar, e pausar no Windows não vira tocar. Aplicativo 199 e núcleo 1.284 testes, 0 falhas.
- **Bloqueio externo (30/12/2026):** o GitHub não inicia mais o Actions deste repositório privado (cobrança: cota gratuita ou limite de gasto). Sem ele não há emulador, pacotes de voz em `/v1/packs` nem entrega ao assinador; a central, pública, continua. Última prova nas cinco versões: `201d970`; em `1f535f6` só a suíte local.
- **ELONEXT TESTE 0.22.0 de `1f535f6`, montado e assinado fora do Actions com a chave de teste:** 46.167.374 bytes, SHA-256 `07c78fb61343b515be2b438c831ce88a353c0dc918aec316015d1e1c5bdd214e`. Aguarda o teste guiado do proprietário. PR 36 da central integrado (`051b5c8`).
- **Falta, em ordem:** PR para a `main`; candidata, com os pacotes de voz publicados pela tarefa `pacotes` de `versao.yml`; uma assinatura.
- **Só com o proprietário:** atualizar o assinador do Termux uma vez, antes da 0.22 (o antigo recusa o APK leve); teste guiado no celular; computador com Windows; entrar com Google e conferir o painel.
- **Régua:** `docs/app/AUDITORIA-95.md`. Emulador e simulação valem até 8,5; 9 ou mais exige o ambiente real.

## Histórico

- **Atualizado:** 2026-12-29. Código em 0.21.0 (2100); a última instalação confirmada no celular é a 0.13.2.
- **Objetivo:** ELONEXT como assistente para qualquer Android arm64, com o POCO X8 Pro só como primeiro aparelho de teste (`docs/app/APARELHOS.md`).
- **Branch:** `claude/intelligent-wright-0x9t47`. O último commit é o topo do branch.
- **main:** `33b0968`, com o PR 8 (merge por ordem do proprietário em 29/12/2026; não aprova pilar). A 0.18.0 e a 0.18.1 estão só neste branch; novo merge exige outra ordem.
- **0.18.1:** um APK só, de 394 MB, sem downloads obrigatórios. Reconhecedor e vozes compactados (`tools/release/modelos/`) e lidos direto do APK; ilha GHOST ONE pelas atividades ao vivo do Android; liberar espaço. Montagem: `tools/release/completar.py`; assinatura: `ASSINAR.cmd`; prova silenciosa no celular: `tools/homologation/silencioso.ps1`. A edição de 1,71 GB foi recusada pelo proprietário: não refazer. **Não repetir:** Parakeet Redux INT2 e encoder ternário perderam precisão. Evidências: `reports/app/HOMOLOGACAO-0.18.1.md`.
- **0.18.0:** telas novas com o robô original, TITAN e NOVA (Supertonic 3), configuração inicial, modelos dentro do APK e os 15 requisitos finais: `reports/app/HOMOLOGACAO-0.18.0.md`. **Não refazer:** robô vetorial e planeta foram recusados pelo proprietário. Assinatura oficial: `tools/release/assinar-elonext.ps1`.
- **No APK:** ELONEXT AI UNIVERSAL (`app/`, `assistant/`), pilares 01, 03 (leitura), 04, 05 e 06. A 0.13.0 trouxe agenda, notas, resumo do dia, aplicativos por função e Central de Permissões (`CHANGELOG.md`).
- **Fora do APK:** pilares 02 e 07. O motivo está em `app/README.md`.
- **Testes:** núcleo 1.119 (22 pulados) e aplicativo 49, 0 falhas (`reports/app/HOMOLOGACAO-0.18.1.md`). Emulador API 36: `docs/app/HOMOLOGACAO.md`.
- **Corrigido nesta rodada:** notificações e agenda ficavam no histórico; compromisso que acaba à meia-noite aparecia no dia seguinte; mensagem de conversa não era reconhecida como mensagem; última letra de botões cortada.
- **Voz e segundo plano (29/12/2026, branch `claude/intelligent-wright-0x9t47`, sem merge):** o microfone não espera mais o reconhecimento; "IT" mal escrito vale antes de um pedido completo. Causas, antes e depois: `reports/app/VOZ-SEGUNDO-PLANO-2026-12-29.md`. **Falta:** os 30 itens no aparelho.
- **0.17.0 (issue 5):** perfil por capacidade, captura que abre em qualquer Android, causa do som ruim, login Google nativo, SDK NEXUS `a44a987`. Evidências e lista única de pendências: `reports/app/HOMOLOGACAO-0.17.0.md`. **Não repetir:** Qwen3-ASR, Whisper small e filtro WebRTC foram medidos e recusados.
- **0.16.0:** central NEXUS (`docs/app/NEXUS.md`, revisão `fdd938b`), voz e achados P2 e P3. Evidências, assinatura, migração e roteiro: `reports/app/HOMOLOGACAO-0.16.0.md`. Ensaio local da central: `tools/nexus/central-local.mjs`. App Check preparado e desligado: `docs/app/APP_CHECK.md`.
- **0.15.0:** voz, segundo plano e segurança. Evidências e pendências: `reports/app/HOMOLOGACAO-0.15.0.md`; segurança: `docs/app/SEGURANCA.md`. Peças novas: `language/SaidOrders`, `voice/HeardRepair`, `voice/VoiceTrial`, tipo `ouvido` no `Lexicon`, `VoiceService.back/offer`.
- **Não refazer:** o visual da 0.14.0 foi aprovado; o Parakeet pt-BR foi avaliado e recusado; as listas `final` do corpus de voz são só para a medição final. O NEXUS foi autorizado em 28/12/2026; Firebase App Check espera a prova no aparelho.
- **0.14.0:** Design System V4, identidade oficial V1 e robô 3D V1.0; roteiro corrigido (V1 e LT). Matriz, notas e pendências: `reports/app/HOMOLOGACAO-0.14.0.md`.
- **0.13.3:** português informal, mudança de horário de lembrete, esquecer pelo assunto, rotinas, modelo em uso e recusa de pagamento corrigidos; teste automático dos 30 módulos num BAT (`tools/homologation/automatico`). Entregue para a segunda rodada, com a entrada de teste que dispensa toques do ADB.
- **0.13.2:** sem leitura de notificações nem acessibilidade, que faziam o Play Protect bloquear a instalação no POCO. Instalada no POCO em 28/12 com a verificação do Play Protect ligada (`reports/app/POCO-2026-12-28.md`).
- **0.13.1:** eco em aparelho sem cancelamento, nome e pedidos falados, kit de homologação. Comparação com os pilares 02 e 07: `docs/app/PILARES_02_07.md`.
- **Pendente:** homologação no aparelho, assinatura com a chave atual, revisão independente, critérios físicos dos pilares, avaliação do pilar 07 com voz real.
- **Bloqueios:** o POCO está ligado ao notebook por Wi-Fi, mas a sessão na nuvem não alcança a rede local; os testes físicos rodam no notebook, pelo kit; a chave de assinatura está só com o proprietário.
- **0.18.2 (29/12/2026, branch `claude/intelligent-wright-0x9t47`):** GHOST ONE com o robô original, atualização pelo aplicativo (`Updates.java`), publicação automática (`.github/workflows/versao.yml`, `tools/release/assinador`) e funções recuperadas sem acesso especial. Evidências e a lista do que ficou de fora por causa do Play Protect: `reports/app/HOMOLOGACAO-0.18.2.md`.
- **0.18.3 (29/12/2026, branch `claude/intelligent-wright-0x9t47`, sem merge):** voz com segunda escuta por nomes (`voice/SpokenNames`, medição em `reports/app/VOZ-MOTORES-2026-12-29.md`); resposta ao chamado (`voice/WakeReply`, `Listener.Sink.onCalled`) e respostas faladas de fábrica; perfis e tratamentos (`context/Personality`); briefing, clima, notícias e assuntos (`core/DayBriefing`, `knowledge/DayNews`, prova com os sites reais: `DayNewsLiveIT -Delx.live=true`). **Falta no aparelho:** pedido completo com outro aplicativo na frente e com a tela apagada, "IT" e "FF" em voz humana, HyperOS com e sem "abrir janelas em segundo plano". O tempo em que a fala do ELONEXT fecha o microfone também só se mede lá.
- **0.19.0 (29/12/2026, branch `claude/intelligent-wright-0x9t47`, sem merge):** catálogo de ações nativas. Peças novas: `agent/InsideApps` (endereços públicos dos aplicativos), brilho e Não perturbe com autorização (`AndroidDevice.own`), conversa do WhatsApp por contato (`ContactPick`), estados na Central de Permissões. Leitura de notificações e acessibilidade continuam só na edição restrita (`docs/app/PLAY_PROTECT.md`). Matriz: `reports/app/COMPATIBILIDADE-0.19.0.md`. **Falta:** conferir cada linha no celular.
- **0.20.1 (29/12/2026, PR 9, integrada na `main`):** resposta pelo volume de mídia (`AudioPlayer.attrs`), uma voz de cada vez e troca para a do celular quando a própria falha, sai muda ou demora demais (`voice/BackedOutput`), ELONEXT TESTE com pacote, chave e canal próprios (`AppEdition`, `NexusReleases`, assinador), textos revistos. Android 17 emulado: som pela mídia e instalação por cima, com um tom no lugar do modelo de voz, que no emulador passa de 3 minutos por frase. **Não repetir** a prova da TITAN em emulador sem aceleração.
- **0.20.3 (29/12/2026, PR 10):** `OtherEdition`: só uma edição ouve por vez; quem cedeu só volta sozinha quando o dono pede. Microfone mudo aparece como "Não estou ouvindo". Robô oculto em repouso fora do aplicativo. Cartão de resposta em `GhostOverlay.result`. Notícias navegáveis em `DayBriefing`. Falta medir em aparelho.
- **Assinador no celular (29/12/2026):** `tools/release/assinador/celular` roda no Termux o mesmo `Assinador.java`; kit com `montar.sh SAIDA CHAVE_DO_TESTE celular`. A chave oficial não sai do celular. Testado em Linux com chave de teste; falta rodar no Termux.
- **0.21.0 (29/12/2026):** só a edição leve. Os modelos de conversa, busca e visão pesados e as enciclopédias saíram do celular (`models/Retired` apaga os antigos uma vez, por nome exato). Conversa, tradução, reescrita e imagem passam pela NEXUS (`nexus/NexusCentral.talk`, `NexusTalkTest`), com autorização para imagem. Conexão em `nexus/NexusLink`, com cinco estados; "Ativo" exige resposta autenticada. APK de 384 MB. Núcleo 1.190 (23 pulados), aplicativo 113, 0 falhas, lint sem erro, revisão independente sem impedimento. **Não testado:** celular, login Google e central reais pelo aplicativo.
- **Próxima ação:** o proprietário testa o ELONEXT TESTE no celular (voz, outros aplicativos abertos, tela apagada). Aprovado, merge do PR 9: a `main` compila o oficial, que é assinado no computador dele depois de rodar `CONFIGURAR.cmd` uma vez e autorizar o código em Painel, Versões.

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

```bash
./gradlew :assistant:intelligence-core:test
```

Emulador: acrescente `-Ppoco.emulator=true` para incluir x86_64. Sem isso o APK só instala em arm64.
- **0.21.0 (29/12/2026):** conversa, vetores, visão generativa e enciclopédias saíram do celular; a central NEXUS responde. Conversa livre, tradução, reescrita, texto criativo e descrição de imagem passam por `CentralSource.talk` e `NexusCentral.look`; fato sem fonte sai com "Sem fonte conferida"; imagem só com autorização guardada (`nexus_images`). `models/Edition` corta os pesados de qualquer catálogo, `models/Retired` apaga os arquivos antigos uma vez, `storage/TempFiles` limita os temporários, `nexus/NexusLink` são os cinco estados. O catálogo antigo ficou só nos testes (`catalogo-0.20`). **Falta:** instalar por cima no aparelho e conferir o espaço liberado e o login.
