# Design System: ELONEXT ULTRA, "Neural Planet 3D — Titanium Edition"

Versão 0.5.0. A identidade é minimalista e premium, com toque gamer sóbrio e futurismo discreto. O app continua 100 % nativo: Android Views e OpenGL ES, sem WebView, sem motor de jogo e sem rede para desenhar nada.

Onde está no código:

| Camada | Arquivo | Testado no host |
|---|---|---|
| Tokens (cores, contraste) | `intelligence-core/.../design/Palette.java` | `DesignSystemTest` |
| Movimento | `design/Motion.java` | `DesignSystemTest` |
| Arquitetura de informação | `design/Navigation.java` | `DesignSystemTest` (nenhuma tela antiga some) |
| Estados do planeta | `design/PlanetMotion.java` | `DesignSystemTest` |
| Qualidade adaptativa | `design/PlanetQuality.java` | `DesignSystemTest` |
| Renderizador de referência | `design/PlanetRaster.java` | `DesignSystemTest` e `scripts/planet-shader-check.sh` |
| Componentes Android | `app-android/.../Ui.java`, `WaveView.java` | compilação, lint |
| Planeta na GPU | `app-android/.../PlanetShader.java`, `PlanetView.java` | shader comparado pixel a pixel com a referência (host) |

## 1. Identidade

- Nome: **ELONEXT ULTRA**. O rótulo do app mudou; o pacote `tech.elonext.ai` e a assinatura continuam os mesmos.
- Marca (`ic_mark.xml`, arte original): um planeta de obsidiana com um veio esmeralda e um anel orbital fino de titânio.
- Wordmark no topo: "ELONEXT ULTRA" em 13 sp, peso médio, espaçamento de letras 0,22.
- Evitado de propósito: pixel art, robôs, cérebros, logo metálico, hologramas exagerados, RGB e excesso de partículas.

## 2. Cores

Há três camadas. As primitivas são as seis cores do dono mais poucas derivadas. Os papéis semânticos são a única coisa que o tema troca. Os componentes só leem papéis.

| Primitiva | Valor | Papel no tema escuro |
|---|---|---|
| Obsidiana | #0C0F12 | fundo; texto sobre o botão primário |
| Carbono | #181D20 | superfície (cartões, barra de navegação) |
| Carbono elevado | #20262A | superfície elevada (campos, botões secundários) |
| Titânio | #343940 | linhas, bordas, anel do planeta |
| Esmeralda | #328D72 | destaque (botão primário, seleção) |
| Esmeralda ativa | #55D6A2 | estado ativo (ícone selecionado, progresso, veios do planeta) |
| Branco platinado | #DFE2E5 | texto |
| Aço | #9AA2A9 | texto secundário |
| Âmbar | #E3A64B | erro discreto e aviso |
| Coral | #E8846E | só para ações destrutivas |

Tema claro: fundo #F1F3F4, superfície #FFFFFF, linha #D3D8DC, texto obsidiana, secundário #4E565D. O destaque fica em esmeralda profunda #1F6B55 (texto branco), aviso em #8A5A12 e perigo em #A8432E.

Contraste, verificado por teste nos dois temas, sobre fundo, superfície e superfície elevada:

| Par | Mínimo exigido |
|---|---|
| Texto | 7:1 |
| Secundário, aviso e perigo | 4,5:1 |
| Destaque como controle | 3:1 |
| Texto sobre o botão primário | 4,5:1 |

O tema é escolhido em Sistema › Ajustes › Aparência: Escuro (padrão), Claro ou Automático (segue o modo escuro do Android).

## 3. Tipografia e forma

- Fonte: a sans do sistema, Roboto ou MiSans no HyperOS. É legível e não pesa no APK. Sem fonte manuscrita. Tamanhos em sp, então seguem o tamanho de fonte do dono.
- Escala: display 26, título 20 médio, cabeçalho 16 médio, corpo 15, sobrelinha 11,5 em maiúsculas, apoio 12,5.
- Números que mudam no lugar (RAM, %, ms) usam algarismos tabulares (`tnum`).
- Forma:
  - cartões com raio de 14 dp;
  - botões, campos e controles com raio de 10 dp;
  - sem pílulas exageradas;
  - grade de 4 dp;
  - alvos de toque de 48 dp.

## 4. Componentes (`Ui.java`)

- **Botões:**
  - primário: esmeralda preenchida, texto obsidiana;
  - secundário: carbono elevado com borda de titânio;
  - terciário: só texto esmeralda;
  - perigo: secundário com texto coral;
  - botão de ícone: 48 dp, com nome falado.

  Todos dão retorno de toque com escala de 97 % em 120 ms.
- **Campo** de texto (48 dp, raio 10).
- **Cartão.**
- **Linha navegável:** título, uma linha de explicação e seta. É usada no hub Sistema.
- **Controle segmentado,** com no máximo três opções.
- **Modais:** diálogo de confirmação, informação e o construtor `Ui.dialog`, que segue o tema.
- **Painel inferior** (`Ui.sheet`): sobe em 300 ms sobre a página escurecida.
- **Barra de navegação inferior:** quatro destinos.
- **Carregadores:**
  - `Ui.progress` é determinado e só aparece com uma fração real;
  - `Ui.loader` é indeterminado e nunca mostra número.
- **Onda de áudio** (`WaveView`): mostra os últimos 40 níveis medidos do microfone. Só redesenha quando chega um nível.
- **Estados:**
  - vazio (`Ui.empty`): o que falta, por quê e a ação que resolve;
  - erro (`Ui.error`): borda âmbar, o que houve, como recuperar e a ação, anunciado ao TalkBack.
- **Toast** do app: painel de carbono acima da navegação, entra e sai em 250 ms, anunciado ao TalkBack.
- **Ícones:** uma família própria em grade de 24 dp, traço de 1,75 dp e pontas arredondadas (`ic_chat`, `ic_memory`, `ic_library`, `ic_system`, `ic_mic`, `ic_back`, `ic_chevron`). São tingidos pelo componente.

## 5. Navegação (interface invisível, 0.8.0)

A tela inicial tem só cinco elementos: o nome discreto, o planeta, uma frase curta de estado, um botão principal e um ícone para a Central de Controle. Não há barra inferior, campo de texto fixo nem contador técnico.

- **Estado** (`design/AssistantState`): 15 estados. Cada um define a frase, o estado do planeta e o que o botão faz (ativar, pausar, interromper, encerrar a conversa).
- **Central de Controle** (`design/Navigation`): 8 categorias fechadas (Assistente, Inteligência, Conhecimento, Identidade e memória, Visão, Automações, Privacidade, Sistema). Só uma abre por vez. Todas as telas anteriores continuam alcançáveis, e o teste `DesignSystemTest` confere isso.
- **Voltar** sobe um nível (tela, Central, Início). No Início, o app vai para segundo plano e a escuta continua.
- **Por voz**: "abre a central", "mostra minhas memórias" e frases parecidas levam direto à tela (`Kind.SCREEN`).
- **Dados técnicos** (tempo, modelo, etapas, memória) saíram das respostas. Ficam em Sistema, em Diagnóstico e no toque longo de cada resposta ("Detalhes").
- **Primeira abertura**: configuração em 5 passos, mostrada uma vez, que pode ser retomada.

## 6. Movimento (`Motion.java`)

| Mudança | Duração |
|---|---|
| Toque em botão | 120 ms |
| Navegação | 240 ms (saída 200) |
| Painéis | 300 ms (saída 250) |
| Estados do planeta | 550 ms, com ease-in-out |
| Pulso de concluído | 600 ms |
| Abertura do planeta | 900 ms, sem bloquear: a conversa responde desde o primeiro quadro |
| Toast | 250 ms |

Com "Remover animações" ligado no Android, as animações de View somem sozinhas. O planeta deixa de girar, as transições ficam instantâneas e ele fica em quadro fixo. O estado continua escrito para o TalkBack ("Planeta: processando").

## 7. O planeta neural

**Aparência** (`PlanetRaster`, especificação; `PlanetShader`, porte para a GPU):

- Esfera de obsidiana com variação mineral delicada: três oitavas de ruído de valor 3D, sem costura.
- Veios esmeralda finos que emitem luz conforme a energia do motor.
- Superfície PBR dielétrica: distribuição GGX, geometria de Smith, Fresnel de Schlick, F0 = 0,04, rugosidade entre 0,26 e 0,52 conforme o mineral.
- Iluminação: uma luz principal neutra, uma luz de contorno esmeralda e o reflexo de um softbox de estúdio.
- Anel orbital fino que passa na frente e atrás da esfera.
- Halo contido.
- Tone mapping ACES aplicado uma vez, só à camada do planeta, que é composta sobre a cor exata da página.

Não há malha: cada pixel intersecta a esfera e o anel analiticamente, um único triângulo na tela. Não há texturas nem arquivos.

**Estados**, todos ligados ao motor real:

| Estado | Origem real | O que se vê |
|---|---|---|
| Repouso | nada em andamento | rotação lenta (6°/s) |
| Ouvindo | `onState` da voz | ondas no anel pelo nível medido do microfone (dBFS); somem 300 ms depois do último nível |
| Processando | início do pedido | rotação acelera (42°/s); cada etapa ou token real dá um impulso que decai |
| Respondendo | `onState("falando")` da voz própria | pulso pelo RMS de cada bloco de 50 ms escrito no alto-falante; com a voz do sistema não há nível, então brilho constante, sem pulso inventado |
| Executando | download de modelo em andamento | arco do anel aceso até a fração real baixada; sem fração, nenhum número |
| Concluído | resposta entregue ou download terminado | um pulso de 600 ms, depois repouso |
| Erro | rota de erro, falha da voz ou do download | âmbar discreto, rotação parada; a explicação e a recuperação aparecem em texto ("veja Sistema › Diagnóstico") |

O modelo de movimento não inventa nível, progresso ou pulso sem a entrada (testado). Que a produção só o alimenta com eventos reais, sem temporizador nem demonstração, é revisão de código; a confirmação no aparelho é a sessão 8.

**Qualidade adaptativa** (`PlanetQuality`, Sistema › Ajustes › Aparência):

| Perfil | Normal | Com o modelo gerando |
|---|---|---|
| Eco | quadro fixo a cada mudança de estado, 50 % de resolução | igual |
| Smart (padrão) | até 30 qps, 75 % | 15 qps |
| Ultra | até 60 qps, 100 % (30 qps em repouso) | 30 qps |
| Gamer | até 24 qps, 50 % (folga para um jogo em segundo plano) | 12 qps |

O estado medido do aparelho só reduz a qualidade, nunca aumenta. As proteções térmicas e de memória nunca são desligadas.

- **Suspenso** (nada desenha): planeta fora da tela, app minimizado (onPause) ou tela desligada. O contexto OpenGL é liberado.
- **Quadro fixo** (o contexto OpenGL é removido; um quadro em software numa thread de prioridade mínima, a cada mudança de estado):
  - memória sob pressão (onTrimMemory ou `lowMemory`, por 60 s);
  - térmico SEVERE ou pior;
  - economia de bateria;
  - animações desligadas no Android;
  - jogo em primeiro plano.
- **Menos quadros:**
  - térmico MODERATE: 20 qps;
  - bateria abaixo de 15 % sem carregar: 15 qps;
  - RAM livre abaixo de 15 %: 15 qps, 50 % de resolução;
  - estado desconhecido: 15 qps.
- Sem OpenGL ES 3: quadros fixos em software, com o motivo no Diagnóstico.

O ritmo vem do Choreographer, com pedido de quadro só quando algo muda (RENDERMODE_WHEN_DIRTY). Erro assentado e repouso com movimento reduzido não geram quadros.

O planeta pode ser desligado em Ajustes. A conversa volta então ao anel simples (`CoreView`, ADR-037), que segue os mesmos estados.

## 8. Acessibilidade

- O estado do planeta é texto (`contentDescription`); nada depende só de cor ou de movimento.
- Títulos são marcados como cabeçalho no Android 9+.
- Destinos e seções anunciam "selecionado".
- O erro e o toast usam região viva.
- Alvos de 48 dp; texto em sp; contraste AA verificado por teste.

Pendente no aparelho: revisão com TalkBack, fonte 200 % e cada tela nos dois temas (HOMOLOGACAO, sessão 8).

## 9. Atalhos e widget

- Atalhos do ícone (`res/xml/shortcuts.xml`): Voz, Conversa e Lembretes. Só abrem a tela, pelo `onNewIntent` da atividade `singleTask`.
- Widget ELONEXT AI (`ShortcutWidget`, `res/layout/widget.xml`): botões Voz e Conversa nas cores Carbono, Titânio, Branco platinado e Esmeralda ativa.
  - Não mostra estado ao vivo e não se atualiza sozinho.
  - Nunca liga o microfone.
- Conferência no aparelho: HOMOLOGACAO, "Atalhos e widget".

## 10. Tokens para o JARVIS

Os mesmos papéis e regras de contraste valem para o JARVIS, com as cores dele. Tokens em [design/titanium-tokens.json](design/titanium-tokens.json) (gerados por `TitaniumTokens.json()`) e guia em [TITANIUM_JARVIS_GUIDE.md](TITANIUM_JARVIS_GUIDE.md).
