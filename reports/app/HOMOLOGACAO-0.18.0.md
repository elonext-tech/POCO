# Aplicativo 0.18.0 (1800): candidata de homologação

Código: `66f9d3d`. Nada aqui foi provado em celular: a última instalação confirmada é a 0.13.2.

## Arquivos

| Arquivo | Tamanho | SHA-256 |
|---|---|---|
| ELONEXT-0.18.0-release-unsigned-arm64.apk (`tech.elonext.ai`) | 29.082.576 | `636afe47fd56d7601cf45eaa9ea46352410e71730292a9460332498838cc1179` |
| ELONEXT-0.18.0-homologacao-leve-arm64.apk | 29.094.168 | `515ec40e4b4959915ddbca3f406e4ca65dfe784f8e0b1205f3ec3d8c7f4d0c34` |
| ELONEXT-0.18.0-homologacao-completo-arm64.apk | 689.748.103 | `69dce6b565270d6fc3bc27716d0ba0ffa6ba3da5e435a8f3ae47e74385c33fd7` |

Assinatura oficial: **bloqueada aqui**, a chave está só com o proprietário. `tools/release/assinar-elonext.ps1` assina e recusa outra chave; com `-Completo` põe os modelos dentro. Ensaiado com PowerShell 7 no Linux, não no Windows. A homologação usa a chave de teste deste ambiente (`fbadd5b3…`), diferente da registrada na central (`05bd7cec…`): uma homologação antiga precisa ser desinstalada antes. A central aceita arquivos de até 100 MiB, então a edição completa não cabe nela.

## Os 15 requisitos

| # | Requisito | Já existia | Agora | Pendente |
|---|---|---|---|---|
| 1 | Recuperação após falhas | CrashLoop, DbRescue | | aparelho |
| 2 | Offline automático | sim | modelos dentro do APK completo | conversa livre é download opcional |
| 3 | Memória editável | sim | | |
| 4 | Identidade e preferências | parcial | configuração inicial aplicada e testada | sincronizar entre aparelhos e versão no computador |
| 5 | Interromper a fala | sim, por voz só com cancelamento de eco | frase preparada não toca depois da interrupção | aparelho |
| 6 | Voz do proprietário | opcional, não autentica sozinha | | modelo (30 MB) fora do APK completo; aparelho |
| 7 | Comandos ambíguos | sim | | |
| 8 | Backup e restauração | memórias | leva também nomes, voz e estilo | |
| 9 | Recuperação segura | modo seguro | | aparelho |
| 10 | Central de privacidade | sim | | |
| 11 | Atividades e tarefas | sim | | |
| 12 | Adaptação ao hardware | DeviceTier | | outros aparelhos |
| 13 | Exclusão de conta e dados | sim | | |
| 14 | Ajuda e diagnóstico | diagnóstico | Ajuda | exportar relatório pelo próprio aplicativo (hoje, pelo kit do PC) |
| 15 | Licenças e atualização | parcial | Licenças e Procurar atualização | assinatura e publicação pelo proprietário |

## Vozes

Motor Supertonic 3 int8 (145 MB, pesos OpenRAIL-M, código MIT), no sherpa-onnx que já existia. TITAN é o perfil 5 e NOVA o 1: as **candidatas** mais próximas, não as vozes das amostras; falta a aprovação do proprietário. Neste computador, 2 threads, com outras tarefas rodando: primeira frase 774 ms (TITAN) e 540 ms (NOVA); síntese de 25,1 s de áudio em 9,2 s e de 24,0 s em 6,9 s. O próprio reconhecedor entendeu com 3 e 4 divergências em 50 palavras; a maior parte é "oito e meia" escrito "8h30". Não medidos: RAM, bateria, latência e naturalidade no celular.

Defeito corrigido: a próxima frase só começava a ser sintetizada depois que a atual terminava (`SpokenOutputTest`).

## Testes automáticos (computador)

- Aplicativo: 49, 0 falhas. Lint: 0 erros, 37 avisos. Todas as telas abrem.
- Núcleo: 1111, 0 falhas, 22 pulados (pulado não é aprovado). Na primeira execução, com outras tarefas pesadas ao mesmo tempo, `ArbiterTest.backgroundNeverOverlapsInteractiveWork` falhou uma vez: o teste depende da ordem entre duas linhas de execução; o `Arbiter` não foi alterado e a suíte inteira passou ao repetir.
- APK completo: 25 arquivos de modelo conferidos com o catálogo, dentro do próprio APK.
- Emulador e celular: não executados. Instalação e atualização sem perda de dados no aparelho: não verificadas; pacote e manifesto são os da 0.17.0 e o código da versão é maior.
