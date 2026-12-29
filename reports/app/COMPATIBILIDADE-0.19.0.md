# Matriz de ações nativas e compatibilidade, 0.19.0

29/12/2026. Protocolo "Native Action & Compatibility".

## Como ler

- **FUNCIONANDO:** visto no celular do proprietário.
- **FUNCIONANDO COM AUTORIZAÇÃO:** visto no celular, com um acesso que ele ligou.
- **PENDENTE DE HOMOLOGAÇÃO:** pronto e aprovado em teste automático; ninguém viu no celular.
- **RESTRITA PELO SISTEMA:** o Android, o Play Protect ou o aplicativo de destino não permite na edição oficial.

**Nenhuma linha está como FUNCIONANDO nesta versão.** A 0.19.0 não foi instalada em aparelho algum. O último registro físico é o da 0.13.2 no POCO X8 Pro (`POCO-2026-12-28.md`). Os testes daqui usam celular simulado: provam que a frase é entendida e que o pedido certo é entregue ao Android, não que o aplicativo de destino mostrou o resultado.

"Todas" em fabricante quer dizer que o caminho é público e igual em qualquer Android. Não quer dizer testado em todas.

## Matriz

| Comando | Executor | Permissão | Fabricante | Teste | Limitação | Estado |
|---|---|---|---|---|---|---|
| Abrir aplicativo; "abre o WhatsApp" | tela inicial do aplicativo | nenhuma; com outra tela na frente, sobreposição ou assistente padrão | todas; HyperOS pede ainda "abrir janelas em segundo plano" | automático | não fecha outro aplicativo | PENDENTE |
| Busca no Instagram, TikTok, Facebook, X, Pinterest, LinkedIn, Netflix, Mercado Livre, Shopee, Amazon e Play Store | endereço público do aplicativo | nenhuma | todas | automático | o aplicativo pode abrir na tela inicial em vez da busca; a resposta avisa onde isso acontece | PENDENTE |
| Perfil no Instagram, TikTok, Facebook, X, Telegram e Pinterest | endereço público | nenhuma | todas | automático | precisa do nome de usuário; duas palavras viram busca | PENDENTE |
| Mensagens do Instagram, X e LinkedIn | endereço público | nenhuma | todas | automático | só abre; não lê | PENDENTE |
| WhatsApp por número | endereço oficial `wa.me` | nenhuma | todas | automático | número sem código do país é tratado como do Brasil; quem envia é a pessoa | PENDENTE |
| WhatsApp de um contato, com ou sem texto | lista de contatos do Android e `wa.me` | nenhuma: só o contato escolhido é lido | todas | automático (frase e confirmação) | pede "confirmo"; quem envia é a pessoa | PENDENTE |
| Texto pronto no WhatsApp e Telegram | compartilhar do Android | nenhuma | todas | automático | a pessoa escolhe a conversa | PENDENTE |
| Ligação, SMS, e-mail | discador, mensagens e e-mail do aparelho | nenhuma | todas | automático | nada é discado ou enviado sozinho | PENDENTE |
| Lanterna | CameraManager, lido de volta | nenhuma | com flash | automático | falha se a câmera estiver em uso | PENDENTE |
| Volume, tocar, pausar e pular | AudioManager e teclas de mídia | nenhuma | todas | automático | o Android não diz se o tocador aceitou a tecla | PENDENTE |
| Buscar e tocar no YouTube e Spotify | busca do próprio aplicativo | nenhuma | todas | automático | tocar sem toque depende do aplicativo e do plano | PENDENTE |
| Brilho num valor | ajuste do sistema, lido de volta | "Modificar configurações", opcional | todas | automático (Android 10 e 16 simulados) | sem o acesso, abre o painel; a curva de brilho muda entre marcas | PENDENTE |
| Não perturbe | NotificationManager, lido de volta | "Acesso ao Não perturbe", opcional | todas | automático (Android 10 e 16 simulados) | se outra regra do celular mantiver o modo, abre o painel | PENDENTE |
| Wi-Fi, Bluetooth, dados, localização e modo avião | painel oficial | nenhuma | todas | automático | o Android não deixa aplicativo comum ligar ou desligar: a pessoa toca | RESTRITA (painel no lugar) |
| Alarme, timer, agenda | relógio e agenda do aparelho | agenda só para leitura | todas | automático | o relógio e a agenda pedem a confirmação deles | PENDENTE |
| Rotas e lugares por perto | aplicativo de mapa ou navegador | nenhuma | todas | automático | nenhuma conhecida | PENDENTE |
| Notas, tarefas, listas, tarefas de amanhã, mensagem de aniversário | motor local | nenhuma | todas | automático | nenhuma conhecida | PENDENTE |
| Traduzir, corrigir, resumir texto livre | modelo de conversa local | nenhuma | memória suficiente | não repetido nesta rodada | sem modelo instalado, avisa | PENDENTE |
| "Olha isso", ler placas | câmera e leitura local | Câmera | com câmera | não repetido nesta rodada | uma imagem por pedido | PENDENTE |
| "Lê a tela" | captura do Android | autorização a cada uso | todas | não repetido nesta rodada | aplicativo protegido aparece preto; é bloqueio dele | PENDENTE |
| Várias ações num pedido | passos conferidos, um a um | as de cada ação | todas | automático | para no primeiro que falha e conta qual | PENDENTE |
| Ler, contar e abrir notificações; responder por elas; "que música é essa" | leitor de notificações | Acesso às notificações | nenhuma na edição oficial | só a lógica, na edição restrita | o Play Protect bloqueia a instalação por arquivo que declara o serviço | RESTRITA |
| Tocar, rolar e escrever em outros aplicativos; trocar de aplicativo | acessibilidade | Acessibilidade | nenhuma na edição oficial | só a lógica, na edição restrita | mesmo bloqueio; a Play proíbe agente autônomo por esse meio | RESTRITA |
| Avisar quando alguém mandar mensagem | nenhum | não se aplica | nenhuma | responde o motivo | exigiria vigiar notificações; a resposta ensina o toque próprio da conversa | RESTRITA |
| Atender, recusar ou encerrar ligação | nenhum | não se aplica | nenhuma | responde o motivo | exige ser o aplicativo de telefone | RESTRITA |

## Fabricantes

A detecção usa o que o Android informa no aparelho: recursos, permissões, serviços e aplicativos instalados. A marca só escolhe o texto do guia de segundo plano. Há guia próprio para Xiaomi, Redmi, POCO, Samsung, Motorola, OPPO, realme, OnePlus, vivo, iQOO, Honor, Huawei, ASUS, Infinix e Tecno; Google Pixel, Sony, Nothing e as demais recebem o caminho padrão do Android. **Nenhuma marca está homologada nesta versão.**

## Play Protect

- O manifesto oficial não declara leitura de notificações, acessibilidade nem SMS, e um teste impede que voltem.
- Permissões novas: `WRITE_SETTINGS` e `ACCESS_NOTIFICATION_POLICY`. As duas são opcionais e começam desligadas. Não estão entre as quatro que a proteção contra fraude cita, mas **a reação do Play Protect a esta versão ainda não foi vista no celular**.
- Decisão sobre cada função retirada e caminhos oficiais: `docs/app/PLAY_PROTECT.md`.

## Testes desta versão

| Conferência | Resultado |
|---|---|
| Núcleo do assistente | 1.165 testes, 23 pulados (pedem modelos ou rede), 0 falhas |
| Aplicativo, em Android simulado | 82 testes, 0 falhas; análise estática sem erro |
| Catálogo de frases | `ActionCatalogTest` (frases) e `NativeActionsTest` (pedido entregue ao Android, com e sem autorização) |
| Regras do projeto | permissões 30, homologação 53, registro válido |
| Edição restrita | compila; não foi instalada nem testada em aparelho |
| APK de teste | 395.738.086 bytes, targetSdk 35, arm64, sem leitura de notificações nem acessibilidade no manifesto final |
| Assinatura | chave de teste; a oficial está só com o proprietário |
| Armazenamento depois de instalado | não registrado: precisa do aparelho |

O CI da 0.18.3 falhou no roteiro automático, que esperava a resposta antiga de "cala a boca". Por isso a 0.18.3 não foi entregue à central. A 0.19.0 corrige o roteiro.

## O que falta

1. Instalar no POCO e percorrer a matriz, com atenção às buscas dentro dos aplicativos, ao brilho e ao Não perturbe.
2. Assinatura oficial e publicação: o assinador do computador do proprietário precisa da configuração única.
3. Versões diferentes do Android no emulador, com o fluxo completo: não feito nesta rodada.
