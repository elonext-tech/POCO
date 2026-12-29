# Checkpoint do aplicativo

- **Atualizado:** 2026-12-29. Código em 0.20.3 (2003); a última instalação confirmada no celular é a 0.13.2.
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
- **Próxima ação:** o proprietário testa o ELONEXT TESTE no celular (voz, outros aplicativos abertos, tela apagada). Aprovado, merge do PR 9: a `main` compila o oficial, que é assinado no computador dele depois de rodar `CONFIGURAR.cmd` uma vez e autorizar o código em Painel, Versões.

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

```bash
./gradlew :assistant:intelligence-core:test
```

Emulador: acrescente `-Ppoco.emulator=true` para incluir x86_64. Sem isso o APK só instala em arm64.
