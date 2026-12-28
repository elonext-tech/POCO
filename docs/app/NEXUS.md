# Central ELONEXT NEXUS no aplicativo

O aparelho continua respondendo sozinho. A central entra só quando ele não sabe, e tudo começa **desligado**: sem conectar a conta, nenhuma conexão com ela é aberta.

| | |
|---|---|
| Central | `https://elonext-nexus.junhodorval649.workers.dev` (muda na compilação com `-PelonextNexus=`) |
| Revisão usada do NEXUS | `a44a987` |
| Copiado sem alteração | SDK Java (`tech/elonext/nexus/`), `CentralChain`, `NexusTokenStore`, teste do SDK e exemplos do contrato |
| Adaptador com um trecho nosso | `NexusCentral`: leva também o aviso de dúvida e o nome da resposta, que o passo 6 da instrução pede. Está marcado com "POCO:" |
| Feito aqui | `NexusSync` (sincronização), `app/.../Nexus.java` (conta, tela e horário) |

Para atualizar: copie de novo os arquivos da nova revisão, rode os testes abaixo e troque a revisão nesta tabela.

## Como funciona

1. **Ordem das respostas:** o próprio aparelho; depois a central da casa, se houver; por último o NEXUS. A política de privacidade que já existia decide o que pode sair.
2. **Conta:** em Conhecimento › Pesquisa online, o proprietário digita o convite ou o código mostrado em outro aparelho dele. "Entrar com Google" abre a lista de contas do Android; não há convite, código nem senha. Sem os serviços do Google, o app oferece a página da central no navegador, onde se gera o código. Quem já está conectado por convite pode "Vincular ao Google" sem perder o que sincronizou.
3. **Credencial:** só a deste aparelho, cifrada com o Android Keystore e fora dos backups. Nenhuma chave de provedor de IA está no APK.
   O convite ou código é digitado uma vez. A credencial só vence depois de um ano sem uso, então o dia a dia não pede código, chave nem senha.
   Trocar de conta desliga as três chaves de sincronização: o que foi liberado para uma conta não vai para outra.
4. **Reconexão:** se a central recusar a credencial, o app a esquece, avisa "Conexão perdida" e oferece conectar de novo. Nada é apagado do celular.
5. **Sincronização:** notas e listas, lembretes e tarefas, e o que foi ensinado. Uma chave para cada, todas desligadas. Roda ao abrir o app (no máximo a cada 15 minutos), a cada 6 horas com internet e bateria boa, ou no botão.
6. **Sem duplicar:** conteúdo igual dos dois lados vira um item só. Se os dois mudaram, fica a versão da conta e a do celular vira outro item.
7. **Nunca é enviado:** conversa, documento, gravação, rotina e item com senha, documento, telefone ou e-mail.
8. **O que chega é dado:** vira nota, lembrete ou memória, nunca ação. Texto com cara de instrução ou de segredo é recusado. Só o aplicativo executa ações, com as confirmações de sempre.

9. **Dúvida:** resposta desatualizada, contestada ou não conferida aparece com aviso e não é aprendida. Se a central pergunta de volta, a pergunta aparece na conversa.
10. **Resposta errada:** em Ações › Não foi útil, o app mostra a pergunta e só com a confirmação envia para revisão. A cópia guardada no celular é apagada.

| Limite | Valor |
|---|---|
| Espera por resposta | 15 s no total; 4 s para conectar |
| Cancelar | interrompe na hora, sem esperar a rede |
| Depois de falha | pausa de 30 s, que cresce; o limite de uso informado pela central é respeitado |
| Cache | 50 MB, 30 dias, só respostas com fonte |

Conhecimento conferido que vem da central fica guardado no aparelho, como já ocorria com a pesquisa. O contrato v1 não tem envio de conhecimento do aparelho para a conta, então só as três listas acima são sincronizadas nos dois sentidos.

"Desconectar" remove o aparelho da conta e apaga a credencial. Sem resposta da central, a credencial sai do celular do mesmo jeito e o app avisa para remover o aparelho pela página da conta.

## Testar com a central de verdade, no computador

O código da central roda localmente com a rede externa simulada. Isso prova o contrato, não a central publicada.

```bash
cp tools/nexus/central-local.mjs <clone do ELONEXT-NEXUS>/ && cd <clone do ELONEXT-NEXUS> && npm ci && npm run build && node central-local.mjs
```

```bash
./gradlew :assistant:intelligence-core:test --tests '*Nexus*' -Delx.nexus=http://127.0.0.1:8787
```

Sem `-Delx.nexus`, `NexusLiveTest` é pulado; os demais usam uma central simulada.

## Entrada com Google: o que falta fora do código

O aplicativo já faz o caminho inteiro (`GoogleSheet`, `GoogleEntry`): a tela de contas do Credential Manager, a troca pelo login do Firebase e o registro na central. Os nomes públicos do projeto vêm da central na hora, então não há chave no APK. Falta o proprietário cadastrar os dois aplicativos no projeto do Firebase, com o SHA-1 e o SHA-256 de cada certificado:

| Pacote | Certificado |
|---|---|
| `tech.elonext.ai` | o oficial, que só o proprietário tem |
| `tech.elonext.ai.homologacao` | o de teste (`reports/app/BUILD.md`) |

Sem esse cadastro o Google recusa e o app oferece o navegador. **Nenhum login real pelo aplicativo foi feito ainda.**

App Check e Play Integrity: [APP_CHECK.md](APP_CHECK.md). Segurança: [SEGURANCA.md](SEGURANCA.md).
