# Central ELONEXT NEXUS no aplicativo

O aparelho continua respondendo sozinho. A central entra só quando ele não sabe, e tudo começa **desligado**: sem conectar a conta, nenhuma conexão com ela é aberta.

| | |
|---|---|
| Central | `https://elonext-nexus.junhodorval649.workers.dev` (muda na compilação com `-PelonextNexus=`) |
| Revisão usada do NEXUS | `d8fe53cde5eca40043ee52784bb5cdac18c17920` |
| Copiado sem alteração | SDK Java (`tech/elonext/nexus/`), adaptador (`NexusCentral`, `CentralChain`), `NexusTokenStore`, teste do SDK e exemplos do contrato |
| Feito aqui | `NexusSync` (sincronização), `app/.../Nexus.java` (conta, tela e horário) |

Para atualizar: copie de novo os arquivos da nova revisão, rode os testes abaixo e troque a revisão nesta tabela.

## Como funciona

1. **Ordem das respostas:** o próprio aparelho; depois a central da casa, se houver; por último o NEXUS. A política de privacidade que já existia decide o que pode sair.
2. **Conta:** em Conhecimento › Pesquisa online, o proprietário digita o convite ou o código mostrado em outro aparelho dele. "Entrar com Google" abre a página da central no navegador; lá se gera o código.
3. **Credencial:** só a deste aparelho, cifrada com o Android Keystore e fora dos backups. Nenhuma chave de provedor de IA está no APK.
4. **Reconexão:** se a central recusar a credencial, o app a esquece, avisa "Conexão perdida" e oferece conectar de novo. Nada é apagado do celular.
5. **Sincronização:** notas e listas, lembretes e tarefas, e o que foi ensinado. Uma chave para cada, todas desligadas. Roda ao abrir o app (no máximo a cada 15 minutos), a cada 6 horas com internet e bateria boa, ou no botão.
6. **Sem duplicar:** conteúdo igual dos dois lados vira um item só. Se os dois mudaram, fica a versão da conta e a do celular vira outro item.
7. **Nunca é enviado:** conversa, documento, gravação, rotina e item com senha, documento, telefone ou e-mail.
8. **O que chega é dado:** vira nota, lembrete ou memória, nunca ação. Texto com cara de instrução ou de segredo é recusado. Só o aplicativo executa ações, com as confirmações de sempre.

| Limite | Valor |
|---|---|
| Espera por resposta | 15 s no total; 4 s para conectar |
| Cancelar | interrompe na hora, sem esperar a rede |
| Depois de falha | pausa de 30 s, que cresce; o limite de uso informado pela central é respeitado |
| Cache | 50 MB, 30 dias, só respostas com fonte |

Conhecimento conferido que vem da central fica guardado no aparelho, como já ocorria com a pesquisa. O contrato v1 não tem envio de conhecimento do aparelho para a conta, então só as três listas acima são sincronizadas nos dois sentidos.

"Desconectar" apaga a credencial do celular. O registro do aparelho na conta some ao apagar a conta ou pela página da central.

## Testar com a central de verdade, no computador

O código da central roda localmente com a rede externa simulada. Isso prova o contrato, não a central publicada.

```bash
cp tools/nexus/central-local.mjs <clone do ELONEXT-NEXUS>/ && cd <clone do ELONEXT-NEXUS> && npm ci && npm run build && node central-local.mjs
```

```bash
./gradlew :assistant:intelligence-core:test --tests '*Nexus*' -Delx.nexus=http://127.0.0.1:8787
```

Sem `-Delx.nexus`, `NexusLiveTest` é pulado; os demais usam uma central simulada.

App Check e Play Integrity: [APP_CHECK.md](APP_CHECK.md). Segurança: [SEGURANCA.md](SEGURANCA.md).
