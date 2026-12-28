# Homologação física — manual (§21)

**Situação: NÃO HOMOLOGADO** (2026-12-20). Nenhuma sessão de desenvolvimento teve acesso ao POCO X8 Pro nem a qualquer aparelho Android. Todo número de desempenho nos outros documentos foi medido no host x86-64 (ou em emulação ARM64 qemu) e não vale como resultado do aparelho. Este manual é o roteiro para o proprietário homologar.

## Preparação

- **APK:**
  - instale o APK de `release/` e confira o SHA-256 contra `release/SHA256SUMS`;
  - certificado esperado: `83d622d4d5dfe863a9df56ed645c404360606044a9af91d621c85b1aa7cf79a5`.
- **Comandos de conferência no computador:**

  ```bash
  sha256sum release/elonext-ai-*.apk
  ```

  ```bash
  apksigner verify --print-certs release/elonext-ai-*.apk
  ```

- **Aparelho:** bateria acima de 80 %, sem carregador nas sessões de bateria, brilho fixo em 50 %, Wi-Fi ligado só para baixar modelos (depois, modo avião nas sessões offline).
- **Coleta com adb (opcional, recomendada):**

  ```bash
  adb shell dumpsys batterystats --reset
  ```

  ```bash
  adb shell dumpsys meminfo tech.elonext.ai
  ```

  ```bash
  adb shell dumpsys thermalservice
  ```

  ```bash
  adb shell dumpsys batterystats tech.elonext.ai
  ```

- Anote em cada item: data, versão do app, modelo ativo, resultado (passou / falhou / não testado) e observação.

## Sessão 0 — instalação do APK de teste (antes de tudo)

O APK de teste desta rodada é o 0.1.0, `versionCode` 100, da revisão integrada na `main` (veja o relatório final). Escolha **um** caminho:

| Caminho | Quando | Passos | Critério |
|---|---|---|---|
| A (recomendado) | já existe o ELONEXT oficial instalado, com dados | 1. Exporte as memórias com senha (Memórias › Exportar). 2. Assine `app-android-release-unsigned.apk` com a chave oficial (SIGNING_PROCEDURE.md, Opção A). 3. `apksigner verify --print-certs` mostra `83d622d4…79a5`. 4. Instale por cima (`adb install -r` ou pelo gerenciador de arquivos). | instala sem desinstalar; memórias, lembretes e modelos continuam; Diagnóstico mostra a versão e o banco v4 |
| B | aparelho sem o ELONEXT, ou teste descartável | Instale `app-android-debug.apk`. Ele é assinado com uma chave de debug; **não** serve por cima do oficial. Para voltar ao oficial depois, desinstale (apaga os dados do debug). | instala; `apksigner verify --print-certs` mostra um certificado diferente do oficial; nenhum resultado de assinatura vale neste caminho |

| # | Ação | Critério |
|---|---|---|
| 0.1 | `sha256sum` de cada arquivo contra o `SHA256SUMS` da entrega | todos conferem |
| 0.2 | Abrir o app depois da atualização (caminho A) | banco migrado sem perda: contar memórias antes e depois |
| 0.3 | Instalar `demo-client-debug.apk` (cliente demonstrativo) | abre; cole no campo o SHA-256 do ELONEXT instalado (o oficial `83d622d4…79a5` no caminho A; no caminho B, o que `apksigner verify --print-certs app-android-debug.apk` mostrar) e toque em "Conectar e registrar"; com o certificado errado, o demo recusa conectar |

## Sessão 1 — 30 minutos: funcionamento básico

| # | Ação | Critério de aprovação |
|---|---|---|
| 1.1 | Abrir sem modelo: "quanto é 15% de 300", "converta 10 km em milhas", "que dia é hoje" | respostas exatas, sem carregar modelo (Diagnóstico) |
| 1.2 | "lembre que minha cor favorita é azul", depois "qual é a minha cor favorita" | responde "azul" pela memória |
| 1.3 | "qual a média de 7, 8,5 e 10" | "8,5", rota ferramenta |
| 1.4 | "Ana é mais alta que Bia. Bia é mais alta que Carla. Quem é a mais baixa?" | "Carla", sem modelo |
| 1.5 | Modelos › instalar Qwen3.5 0.8B e EmbeddingGemma; pausar, fechar o app, continuar | download retoma; SHA-256 confere |
| 1.6 | Modelos › Medir 0.8B e 2B | anotar tok/s, tempo de carga, RSS, variante do motor |
| 1.7 | Conversa livre de 10 turnos | streaming visível; botão Parar interrompe em < 1 s; núcleo visual só se move com eventos reais |
| 1.8 | "Maria comprou 3 cadernos de 12 reais e uma caneta de 4 reais. Quanto ela gastou?" | "40" com a conta conferida |
| 1.9 | "calcule 2 mais 3 e depois me lembre de comprar pão amanhã às 8" | plano com 2 linhas; lembrete aparece em Lembretes |

## Sessão 2 — 2 horas: voz, documentos, visão, segurança

| # | Ação | Critério |
|---|---|---|
| 2.1 | Voz › Calibrar; conversa por voz a **30 cm, 1 m, 2 m, 3 m e 5 m** (ambiente silencioso e com TV ligada) | anotar acertos de 10 frases por distância e falsos disparos da palavra de ativação em 10 min |
| 2.2 | Interromper a resposta falada (barge-in) | a fala para em < 0,5 s e o pedido novo é ouvido |
| 2.3 | Biblioteca: importar .docx, .md e um PDF escaneado; perguntar algo de cada um | citação correta (documento e página) |
| 2.4 | Pergunta sem resposta nos documentos | abstenção ("não encontrei"), sem inventar |
| 2.5 | Visão: ler uma foto real de documento e uma tabela | texto e números conferidos à mão |
| 2.6 | Memórias › Exportar com senha; importar com senha errada; importar com a certa | senha errada recusada sem importar nada; certa restaura |
| 2.7 | Memórias › Restaurar cópia local (no dia seguinte à instalação) | cópia encontrada e restaurada |
| 2.8 | Integrações › instalar `docs/plugins/cozinha.json`; usar antes e depois de ativar | só funciona ativado |
| 2.9 | Ponte: instalar o demo client; aprovar só `chat`; pedir memória; depois conceder `memory.read` | recusado e depois permitido |
| 2.10 | Demo › Contrato; Imagem sem `vision` e depois com `vision` (foto real) | revisão 2 no contrato; `not_approved` e depois descrição real |
| 2.11 | Demo › três Perguntar seguidos; Cancelar no meio de uma geração | o terceiro recebe `busy`; o cancelado recebe `cancelled` e o motor fica livre |
| 2.12 | Demo: forçar parada do demo durante uma geração; forçar parada do ELONEXT e reabrir o demo | geração do demo interrompida; demo reconecta sozinho |
| 2.13 | Demo › Revogar o demo em Integrações e Perguntar | `not_approved` imediato |

## Sessão 3 — 8 horas: uso contínuo e recursos

| # | Ação | Critério |
|---|---|---|
| 3.1 | Uso intercalado (uma conversa a cada 15 min, voz ligada em sessão) por 8 h | sem travamento nem reinício do app |
| 3.2 | `dumpsys meminfo` a cada 2 h | RSS sem crescimento contínuo (sem vazamento) |
| 3.3 | Abrir um jogo por 30 min | perfil Gamer descarrega modelos (Diagnóstico); jogo sem queda perceptível |
| 3.4 | Temperatura (`dumpsys thermalservice`) durante 20 min de geração contínua | redução de threads/recusa segura antes de estado crítico |
| 3.5 | Bateria (BATTERY_BENCHMARK.md) | anotar % por hora em repouso com voz ligada e desligada |
| 3.6 | Lembrete para daqui a 3 min com a tela desligada | anotar o atraso (Doze pode adiar) |

## Sessão 4 — 24 horas: estabilidade e recuperação

| # | Ação | Critério |
|---|---|---|
| 4.1 | Deixar o app com voz em segundo plano por 24 h | serviço continua ou é reiniciado pelo sistema sem perda de dados |
| 4.2 | Forçar parada do app no meio de uma resposta | ao reabrir, memórias e lembretes intactos; Guardian registra a falha |
| 4.3 | Reiniciar o aparelho | lembretes pendentes reagendados |
| 4.4 | Encher a memória (abrir vários apps pesados) e pedir uma geração | recusa clara por falta de memória, sem fechar o app |
| 4.5 | Conferir Diagnóstico › auditoria | registra exportações, plugins, cópias locais e recusas, sem senhas ou textos privados |

## Sessão 5 — cenários das etapas 13 a 19

| # | Ação | Critério | Comando ou medida |
|---|---|---|---|
| 5.1 | Escuta com a tela desligada por 30 min | continua ouvindo ou para com aviso; nada falha em silêncio | `dumpsys activity services tech.elonext.ai` |
| 5.2 | Receber uma chamada telefônica durante a escuta | a escuta pausa na chamada e volta depois (Diagnóstico › Segundo plano mostra "chamada") | — |
| 5.3 | Free Fire ou Free Fire MAX por 20 min com e sem o ELONEXT em segundo plano (perfil Automático) | diferença de FPS < 5 %; perfil Gamer ativo; modelos descarregados; temperatura anotada | FPS pelo contador do HyperOS ou `dumpsys gfxinfo com.dts.freefireth` (MAX: `com.dts.freefiremax`); `dumpsys thermalservice` |
| 5.4 | Motor parado: durante uma geração, `adb shell kill -STOP <pid do elxengine>` | o watchdog cancela e encerra o motor; a próxima pergunta funciona | `adb shell ps -A | grep elxengine` |
| 5.5 | Três falhas seguidas do app (forçar parada 3 vezes em 10 min) | modo seguro no Diagnóstico; nada reinicia sozinho | — |
| 5.6 | Modelo corrompido: alterar um byte de um `.gguf` com `adb shell` (build debug) ou removê-lo | Modelos › Verificar acusa SHA-256 divergente; a recuperação automática baixa de novo ou pede ação | — |
| 5.7 | Modelo de ASR corrompido | a voz cai para o reconhecedor do sistema, com aviso | — |
| 5.8 | Ajustes › Apagar todos os meus dados | confirmação lista o que vai e o que fica; depois, Memórias e Biblioteca vazias; auditoria registra o apagamento | — |
| 5.9 | Diagnóstico › Segurança | mostra o armazenamento protegido pela credencial (FBE) e "auditoria íntegra" | — |
| 5.10 | Memórias › Restaurar cópia local (Keystore) no dia seguinte | cópia encontrada e restaurada | — |
| 5.11 | Integrações › instalar `docs/plugins/cozinha.json`, ativar, usar, Revogar, tentar ativar | funciona só ativado; revogado não ativa | — |
| 5.12 | Núcleo visual: conversa com o aparelho frio; ligar a economia de bateria; desligar as animações (Opções do desenvolvedor › escala 0) | Diagnóstico › Efeitos visuais muda para FULL, STILL e STILL, com o motivo certo; geração sem queda de tok/s com o núcleo FULL e com o STILL | anotar tok/s nos dois casos |
| 5.13 | TalkBack ligado em todas as telas | cada botão tem nome; o núcleo anuncia o estado | — |
| 5.14 | Ponte: itens 2.9 a 2.13 com o cliente demonstrativo | todos os códigos reais (`not_approved`, `busy`, `cancelled`, `timeout`) aparecem no log do demo | — |
| 5.15 | Atualização: instalar por cima um APK com `versionCode` maior e a mesma assinatura | dados intactos; com outra assinatura, o Android recusa (não desinstale) | — |
| 5.16 | Conversa: "abra o WhatsApp", "abra a câmera", "abra o Free Fire" | o app certo abre; nome ambíguo pergunta qual; app ausente diz que não encontrou | — |
| 5.17 | "pesquise previsão do tempo na internet"; "crie um alarme para 7 e 30"; "inicie um timer de 5 minutos" | navegador e relógio abrem com o pedido preenchido; conferir o alarme criado | — |
| 5.18 | "ligue para" um número seu; responder "cancela"; repetir e responder "confirmo" | nada acontece sem "confirmo"; com ele o discador abre só preenchido | — |
| 5.19 | Os comandos 5.16 com a tela bloqueada e pela escuta por voz com o app em segundo plano | bloqueado: recusa e pede desbloqueio; segundo plano: anotar se o HyperOS deixa abrir | — |
| 5.20 | Atualização da 0.2.0 (versionCode 2) e da 0.1.0 (100) para a 0.3.0 (300) | instala por cima; plugins, memórias e conversas intactos; Integrações mostra os plugins | — |

## Sessão 6 — métricas de recursos (anotar em todas as sessões)

| # | Medida | Como |
|---|---|---|
| 6.1 | RAM: RSS e PSS do app e do motor, em repouso, gerando com o 0.8B e com o 2B, e com a visão carregada | `adb shell dumpsys meminfo tech.elonext.ai` (PSS total) e `adb shell ps -A -o PID,RSS,NAME | grep elx` |
| 6.2 | tok/s e latência até o primeiro token | Modelos › Medir; metadados da resposta na Conversa |
| 6.3 | Banco: tempo de abertura e de 100 buscas na Biblioteca | Diagnóstico; base para a avaliação do SQLCipher (SQLCIPHER_EVALUATION.md) |
| 6.4 | Temperatura e bateria por hora | `dumpsys thermalservice`; `dumpsys batterystats tech.elonext.ai` |

## Resultados reais da 0.3.0 no POCO X8 Pro (relatados pelo proprietário em 2026-12-21)

Estes resultados vieram do uso real no aparelho, relatados no chat pelo proprietário. Eles não foram coletados pelo roteiro acima e não têm arquivos de log anexados.

| Item | Resultado no aparelho (0.3.0) | Causa encontrada | Correção (0.4.0), não reverificada no aparelho | Teste no host |
|---|---|---|---|---|
| "Qual é meu nome?" | falhou: respondeu "Meu nome é…" | pergunta do usuário respondida com a identidade do assistente | perfis USER_PROFILE e ASSISTANT_PROFILE separados (`Identity`), perspectiva em 2ª pessoa, sem LLM | IdentityTest: 95 variações e 13 negativas, com os casos do aparelho reconstruídos |
| "Quem sou eu?" | falhou: foi ao LLM e foi recusada | sem regra determinística | USER_WHO lido da memória | IdentityTest |
| "Como eu me chamo?" | falhou: deu a identidade do assistente | igual ao primeiro | igual ao primeiro | IdentityTest |
| Nome guardado como preferência; preferências como episódio | falhou | classificação por camada só pelo verbo | `MemoryTaxonomy`, reclassificação não destrutiva com histórico | MemoryTaxonomyTest |
| Wikipédia PT instalada (3019 MB): "Dispersão de Rayleigh" | falhou: "Nada encontrado com evidência suficiente" | o botão Pesquisar da Biblioteca só consultava os documentos importados, nunca os pacotes; a conversa só consultava pacotes em perguntas | Pesquisar consulta os pacotes, busca por título exato, diagnóstico por parte, Reparar índice, resposta extrativa sem LLM | KnowledgePackTest, LowMemoryAnswersTest |
| onTrimMemory 20 repetido; orçamento de modelos zerado | falhou | nível 20 (UI_HIDDEN) descarregava todos os modelos; reserva fixa de 28 % da RAM, ≈ 2,1 GB num aparelho de 8 GB, que zera o orçamento com cerca de 2 GB livres (estimado pelo código, não relatado) | 20 não descarrega; reserva = limiar do sistema + 1 GB, nunca acima da regra antiga; calor e memória baixa continuam vencendo | LowMemoryAnswersTest |
| Fala ignorada sem aviso | relatado | motivo do descarte só no diagnóstico de voz | a tela mostra "não respondi: motivo (ouvi: …)"; a palavra de ativação tolera a vogal final ("Elonéxi") | VoiceCoreTest |

## Sessão 7 — reteste da 0.4.0 no POCO X8 Pro

Instale a 0.4.0 assinada por cima da 0.3.0, sem desinstalar. Antes e depois da sessão, rode `scripts/poco-collect.ps1` (Windows) ou `scripts/poco-collect.sh`. Ele só lê dados: não coleta conversas nem memórias.

| # | Passo | Esperado |
|---|---|---|
| 7.1 | Diagnóstico › Instalação e migração | tudo certo: assinatura oficial, versionCode 400, esquema no último, arm64-v8a, página informada, "Atualizado sobre uma instalação anterior", memórias mantidas |
| 7.2 | "Qual é meu nome?", "Quem sou eu?", "Como eu me chamo?", "qual meu nome", "qm sou eu" | "Seu nome é Jinho Dorval." sem carregar modelo (Diagnóstico: modelo carregado continua o mesmo) |
| 7.3 | "Qual é o seu nome?", "Quem é você?" | identidade do ELONEXT |
| 7.4 | Memórias: filtros por categoria; abrir uma memória e corrigir a categoria | o nome aparece em Identidade; a correção fica no histórico; nada é apagado |
| 7.5 | Biblioteca › Wikipédia › Verificar | partes, MB, artigos, "registrada para busca", "índice responde" |
| 7.6 | Biblioteca › Reparar índice (aparelho carregando) | adiciona o índice de títulos; não baixa nada; ao final, Verificar mostra "busca por título" |
| 7.7 | Pesquisar "Dispersão de Rayleigh", "Santos Dumont", "Fotossíntese"; na conversa, "Dispersão de Rayleigh" e "por que o céu é azul?" | artigo certo primeiro, com fonte e data |
| 7.8 | Sair do app 10 vezes e voltar (logcat-trim) | onTrimMemory 20 não descarrega o modelo; Diagnóstico mostra o orçamento acima de zero com ≥ 2,5 GB livres |
| 7.9 | Instalar a Wikipédia 2026 (Wi-Fi, carregando; ≈ 6,6 GB de download) | primeiro "Conferindo tamanho e SHA-256 oficiais", depois download e construção retomáveis; a base 2023 continua consultada; anotar tempo, tamanho final e RAM |
| 7.10 | Voz: falar sem a palavra de ativação; falar "Elonéxi, que horas são" | "não respondi: sem palavra de ativação (ouvi: …)"; a segunda responde |
| 7.11 | Comandos: "abre as configurações de wi-fi", "pausa a música", "aumenta o volume", "quanto de bateria eu tenho?" | painel abre; mídia e volume obedecem; bateria lida sem abrir nada |
| 7.12 | Relatório: Conversa › pedir um resumo › Salvar relatório em PDF e DOCX | arquivos abrem no leitor do aparelho |

## Sessão 8 — redesenho 0.5.0 no POCO X8 Pro

Instale a 0.5.0 assinada por cima da 0.4.0, sem desinstalar. Rode `scripts/poco-collect` antes e depois. Ele agora também grava `quadros.txt` (gfxinfo).

| # | Passo | Esperado |
|---|---|---|
| 8.1 | Sistema › Diagnóstico › Instalação e migração | assinatura oficial, versionCode 500, memórias, documentos, modelos, Wikipédia e ajustes mantidos |
| 8.2 | Percorrer os quatro destinos e cada seção (Conversa/Voz, Memórias/Aprendizado, Biblioteca, Sistema e seus seis itens) | todas as funções da 0.4.0 presentes; "‹ Sistema" volta ao hub; abrir pelo lembrete leva a Lembretes |
| 8.3 | Conversa: pedir algo ao modelo | planeta acelera (Processando), pulsa ao concluir, volta ao repouso; com erro fica âmbar e mostra o motivo |
| 8.4 | Voz: escuta contínua, falar | ondas no anel seguem a voz e param no silêncio; ao responder com a voz própria o núcleo pulsa com o áudio |
| 8.5 | Baixar um modelo e voltar à Conversa | planeta em Executando com o arco igual à porcentagem da tela Modelos; pulso ao terminar |
| 8.6 | Ajustes › Aparência: Eco, Smart, Ultra, Gamer; planeta desligado | Diagnóstico mostra o plano (modo, qps, resolução, motivo); desligado volta ao anel simples |
| 8.7 | Desempenho com o planeta em Ultra, em Eco e desligado: Modelos › Medir com o mesmo modelo | anotar tokens/s, RAM (meminfo) e temperatura nas três situações; o planeta não pode reduzir tokens/s de forma perceptível |
| 8.8 | Minimizar, apagar a tela, abrir um jogo, ligar economia de bateria | Diagnóstico: suspenso ou quadro fixo com o motivo certo; gfxinfo sem quadros com o app em segundo plano |
| 8.9 | 30 minutos de conversa com o planeta em Smart | sem aquecimento anormal; anotar bateria antes e depois |
| 8.10 | Android: Remover animações; tamanho de fonte máximo; TalkBack | planeta parado com o estado lido em voz ("Planeta: processando"); textos sem cortes; destinos anunciam "selecionado" |
| 8.11 | Tema Claro e Automático | todas as telas legíveis; o planeta fica sobre a cor da página, sem caixa |
| 8.12 | Sem internet (modo avião) | planeta e todas as telas funcionam |

## Sessão 9 — 0.6.0 no POCO X8 Pro

Instale a 0.6.0 assinada por cima da 0.5.0, sem desinstalar. Rode `scripts/poco-collect` antes e depois.

| # | Passo | Esperado |
|---|---|---|
| 9.1 | Sistema › Diagnóstico › Instalação e migração | assinatura 83d622d4, versionCode 600, banco v7; memórias, documentos, modelos, Wikipédia, lembretes e ajustes mantidos |
| 9.2 | Conversar, trocar o tema, ligar e desligar o planeta, girar, minimizar, reiniciar o app e o aparelho | a conversa volta inteira, com rota, data e fontes |
| 9.3 | Histórico: abrir, renomear, buscar, exportar e excluir uma conversa; "Nova conversa" | cada ação funciona; o arquivo exportado abre como Markdown |
| 9.4 | Anexar uma imagem, um vídeo curto, um PDF e um DOCX pelo clipe | o resultado aparece na conversa; o documento entra na Biblioteca |
| 9.5 | Toque longo numa resposta › Copiar e Compartilhar | texto completo copiado; folha de compartilhar do Android abre |
| 9.6 | Pergunta longa ao modelo e "Parar" | a geração para em até 2 s |
| 9.7 | Digitar com o teclado aberto | campo e botões continuam visíveis |
| 9.8 | Dizer "meu celular é um POCO X8 Pro" e "estou trabalhando no ELONEXT"; depois "qual é meu celular?" e "em que projetos estou trabalhando?" | respostas certas, sem "lembre que"; "minha senha é 1234" não aparece em Memórias |
| 9.9 | Modo avião: "Por que o céu é azul?", "O que é fotossíntese?", "Quem foi Santos Dumont?", "Como funciona a gravidade?", "O que é um vírus?", "Qual a diferença entre vírus e bactéria?" (com o ZIM real instalado) | resposta do pacote Wikipédia com a fonte, ou "não encontrei" honesto |
| 9.10 | Planeta: repouso, ouvindo, pesquisando, gerando, falando, tarefa, baixando, indexando, confirmação, concluído, erro | estado certo e lido pelo TalkBack; sem porcentagem sem fração real |
| 9.11 | Voz própria respondendo | o pulso acompanha o som que sai, sem adiantar |
| 9.12 | Remover animações, fonte máxima, TalkBack, tema claro | arco parado, textos sem corte, rótulos lidos |
| 9.13 | Modelos › Medir com o planeta em Ultra, Eco e desligado | anotar tokens/s, RAM (meminfo), temperatura e bateria |
| 9.14 | Free Fire 15 minutos com o ELONEXT em segundo plano e sem ele | anotar FPS médio (gfxinfo/ferramenta do jogo); meta < 5 % de diferença |
| 9.15 | 1 hora de uso, tela desligada, segundo plano | sem encerramento inesperado; Diagnóstico mostra o motivo das pausas |
| 9.16 | demo-client: conectar, ver health/capabilities, perguntar, cancelar, revogar no ELONEXT | após revogar, a próxima chamada é recusada |
| 9.17 | (Só com autorização) JARVIS com o patch, flag `elonext_brain` desligada e ligada | desligada: comportamento atual; ligada: respostas do ELONEXT e fallback local se ele estiver fechado |

## Sessão 10 — 0.7.0 no POCO X8 Pro

Use o `ELONEXT-ULTRA-v0.7.0.apk` já assinado da entrega (confira com `sign-release.ps1 -VerifyOnly`) ou assine o não assinado no ACHI (`sign-release.ps1`, RELEASE_NOTES_0.7.0.md), e instale **por cima** da 0.6.0, sem desinstalar. Antes, faça Memórias › Exportar com senha e rode `scripts/poco-collect`; rode de novo no fim.

| # | Passo | Esperado |
|---|---|---|
| 10.1 | Sistema › Diagnóstico › Instalação e migração | assinatura 83d622d4, versionCode 700, banco v9; memórias, conversas, documentos, modelos instalados, Wikipédia, cadastro vocal, vocabulário, aprendizado, plugins, rotinas, lembretes e ajustes mantidos |
| 10.2 | Abrir o planeta, a Conversa, Memórias, Biblioteca e Sistema; girar e minimizar | planeta 3D e as quatro áreas como na 0.6.0, sem fechar |
| 10.3 | demo-client 0.2.0 assinado (vem com a 0.7.0): conectar, ver health e capabilities, perguntar, cancelar; em Integrações › Alterar, marcar "ler o vocabulário que aprendi com você" e "ensinar vocabulário" e tocar em "Vocabulário" e em "Sugerir forma = significado" (ex.: `zap = whatsapp`); revogar no ELONEXT | como 9.16; "Vocabulário" mostra o JSON com as entradas ativas; a sugestão aparece como candidata na tela de vocabulário do ELONEXT e só vale depois de confirmada; depois de revogar, os dois botões recebem recusa |
| 10.4 | Tradução: itens TR.1 | como em TR.1 |
| 10.5 | Itens novos desde a 0.6.0, nas suas tabelas: EV.1, PA.1, P.1, P.2, H.1, PL.1, V.T36, AT.1, R.1–R.4, AU.1, PF.1, CT.1, TL.1, OR.1, MS.1, ON.1, DV.1, EB.1, G.T47, A.1, A.2 | cada um como descrito; anote passou, falhou ou não testado |
| 10.6 | "Entender a tela" | o Android pede o consentimento a cada uso; a notificação some ao terminar; nada fica salvo |
| 10.7 | Medir com o modelo ativo (Modelos › Medir), 20 min de conversa e 1 h em segundo plano | anotar tokens/s, RAM (meminfo), temperatura e bateria; nada de encerramento inesperado |
| 10.8 | ELONEXT 0.7.1 e JARVIS (IT) 3.4.1 assinado com a chave nova do JARVIS, instalado pela `MIGRACAO_CHAVE.md` do Javis- (a chave mudou, não instala por cima do 3.3.0): seguir a HOMOLOGACAO.md do JARVIS, §6 (6.1–6.14) | o IT aparece em Integrações com o certificado `68cfe204…a29d` e a linha “Certificado oficial do JARVIS conferido”; só as capacidades aprovadas funcionam; com o ELONEXT parado ou revogado o IT responde com o modelo local; nunca dois LLMs carregados ao mesmo tempo |

## Sessão 11 — 0.8.0 (ELONEXT IA PRO) no POCO X8 Pro

Instale `ELONEXT-IA-PRO-v0.8.0.apk` **por cima** da 0.7.4, sem desinstalar. Antes, exporte as Memórias com senha (Central › Memória › Exportar). A sessão deve ter pelo menos 10 minutos de uso contínuo da voz (11.14). Anote cada item como passou, falhou ou não testado. Teste feito só no computador ou com simulação não vale aqui.

| # | Passo | Esperado |
|---|---|---|
| 11.1 | Instalar por cima e abrir | sem pedir para desinstalar; certificado 83d622d4; versionCode 800; memórias, conversas, lembretes, modelos e ajustes mantidos |
| 11.2 | Tela inicial | planeta, estado real e um botão; Central com 8 categorias recolhidas |
| 11.3 | Falar "IT, abre o WhatsApp" e "IT, abre o FF" | abre o WhatsApp e depois o Free Fire, sem pedir confirmação |
| 11.4 | Digitar "IT, abre o zap" | abre o WhatsApp (o nome no texto não atrapalha) |
| 11.5 | "que horas são?", "aumenta o volume", "toca uma música" | hora certa; volume sobe; o player toca |
| 11.6 | "liga o wifi" | abre o painel do Wi‑Fi com a frase dizendo que o Android não deixa ligar sozinho |
| 11.7 | "olha para mim" | pede a câmera na primeira vez; abre a frontal; fecha sozinha depois de 1 minuto sem uso |
| 11.8 | "meu dentista é na quinta às 10h" e depois "me lembra disso amanhã" | guarda a memória; cria o lembrete para amanhã com o título do dentista; o aviso chega na hora |
| 11.9 | No dia seguinte: "o que eu te falei ontem?" | resume a conversa do dia anterior |
| 11.10 | "a fotossíntese" e depois "explica isso para mim" | responde do pacote essencial, sem internet e sem modelo baixado |
| 11.11 | "manda mensagem pra Ana dizendo que chego às 8" | pede confirmação; depois de "confirmo", escolhe a Ana nos contatos e abre a mensagem com o texto, sem enviar |
| 11.12 | "aumenta o volume e abre o spotify depois coloca um timer de 5 minutos", depois "confirmo" | mostra o plano; executa os três passos; Central › Agentes mostra "Controle do Android" em cada passo |
| 11.13 | "qual a capital da Austrália?" sem modelo de conversa | diz que ainda não sabe; não inventa |
| 11.14 | Voz por 10 minutos seguidos (palavra de ativação, perguntas, comandos, interrupção falando por cima), incluindo uma ligação recebida no meio | a escuta volta depois da ligação; o indicador só aparece com o microfone aberto; "para de ouvir" desliga na hora |
| 11.15 | Tela desligada com a escuta ligada por 5 minutos | segue a regra do Android (notificação do serviço em primeiro plano); não é encerrado pelo HyperOS. Se for, anote |
| 11.16 | `adb shell dumpsys meminfo tech.elonext.ai` com e sem a voz, e com o modelo de conversa ativo | anotar a RAM; nunca dois modelos de linguagem carregados |

## Sessão 12 — 0.9.0 (ELONEXT IA PRO) no POCO X8 Pro

Instale `ELONEXT-IA-PRO-v0.9.0.apk` **por cima** da versão instalada, sem desinstalar, depois de exportar as Memórias com senha. Faça antes os itens da sessão 11 que ainda não foram feitos. Mínimo de 10 minutos de voz contínua (12.10). Só vale o que for feito no aparelho.

| # | Passo | Esperado |
|---|---|---|
| 12.1 | Instalar por cima e abrir | sem pedir para desinstalar; certificado 83d622d4; versionCode 900; dados mantidos |
| 12.2 | Falar, nesta ordem: "IT, abre FF", "IT, abre o Zap", "IT, aumenta o volume", "IT, toca uma música", "IT, abre a câmera" | cada um executa na hora, sem "confirmo"; nenhum é ignorado em silêncio |
| 12.3 | "abre o zap aumenta o volume e liga a lanterna" (falado, sem vírgulas) | volume e lanterna primeiro, WhatsApp por último, sem pedir confirmação |
| 12.4 | "IT, me lembra amanhã" logo ao abrir | pergunta "Lembrar do quê?"; não cria lembrete vazio |
| 12.5 | "meu dentista é na quinta às 10h", depois "IT, me lembra amanhã" | lembrete para amanhã às 9h com o título do dentista |
| 12.6 | "pesquisa sobre fotossíntese e me lembra amanhã às 9" | responde com a fonte e cria o lembrete com a primeira frase achada; Central › Agentes mostra Conhecimento e Organizador nos passos |
| 12.7 | "IT, olha para mim", perguntar o que está vendo, e depois "IT, o que você sabe sobre isso?" | câmera só com autorização; descreve; a pergunta seguinte fala do que foi visto; câmera fecha sozinha |
| 12.8 | Central › Privacidade: cadastro visual voluntário (se disponível nesta versão) e depois "olha para mim" | pede consentimento; diz "Reconheci você" para o dono e "Não reconheço como o dono" para outra pessoa, sem nomear ninguém; "apagar" remove o cadastro |
| 12.9 | Central › Conhecimento: baixar "Legislação federal brasileira" (≈ 45 MB baixados, ≈ 186 MB instalados), depois "qual o prazo para desistir de uma compra pela internet?" e "quem descobriu o Brasil?" | o download continua de onde parou se a rede cair; a primeira cita a Lei 8.078, art. 49; a segunda não é respondida com uma lei |
| 12.10 | Voz por 10 minutos seguidos com WhatsApp e um jogo abertos, uma ligação no meio e a tela apagada por 3 minutos | a escuta volta depois da ligação; o HyperOS não encerra o serviço; anotar travamentos |
| 12.11 | `adb shell dumpsys meminfo tech.elonext.ai`, `adb shell dumpsys batterystats tech.elonext.ai` e `adb shell dumpsys thermalservice` antes e depois de 12.10 | anotar RAM (PSS), bateria gasta e temperatura; nunca dois modelos de linguagem carregados |
| 12.12 | `adb logcat -d | grep -iE "elonext|AndroidRuntime"` depois da sessão | sem FATAL EXCEPTION; anotar erros |

## Sessão 13 — 0.9.1 no POCO X8 Pro (lista curta do proprietário)

Instale `ELONEXT-IA-PRO-v0.9.1.apk` **por cima**, sem desinstalar; antes, exporte as Memórias com senha. Faça também os itens da sessão 12 que ficaram pendentes (12.2 a 12.12, que valem para esta versão). Só vale o que for visto no aparelho.

| # | Passo | Esperado |
|---|---|---|
| 13.1 | Instalar por cima e abrir | sem pedir para desinstalar; certificado 83d622d4; versionCode 901; conversas, memórias e modelos mantidos |
| 13.2 | Selecionar um texto em outro app › "Perguntar ao ELONEXT"; depois "resume isso" | o ELONEXT abre com o texto como assunto e resume; senha ou código no texto aparece redigido |
| 13.3 | Compartilhar uma foto da galeria para o ELONEXT | abre a visão com a foto, sem ligar a câmera |
| 13.4 | "aqui é minha casa" e depois "quando eu chegar em casa, liga o Wi-Fi" | pede a localização só nessa hora; a rotina aparece em "quais são minhas rotinas"; ao chegar com o ELONEXT aberto, dispara |
| 13.5 | "roda este código: print(sum(range(10)))" e depois "roda este código: import os" | responde 45; recusa o import, dizendo que o interpretador é isolado |
| 13.6 | Central › Modelos: instalar o classificador de imagens; apontar a câmera para uma xícara e perguntar "o que é isso?" | diz o objeto ou "não tenho certeza"; nunca inventa |
| 13.7 | Central › Conhecimento › Legislação: "qual o prazo para desistir de uma compra pela internet?" | a resposta cita o art. 49 do CDC (7 dias) |
| 13.8 | Central › Desempenho: ligar a GPU (se o interruptor aparecer) e fazer 3 perguntas | responde; se ficar mais lento ou falhar, volta para a CPU sozinho e registra; anotar tok/s com e sem GPU |
| 13.9 | Comparar o 0.8B e o 2B (Central › Modelos › Medir) | anotar tok/s, RAM (PSS) e temperatura; nunca dois modelos de linguagem carregados |
| 13.10 | `adb logcat -d \| grep -iE "elonext\|AndroidRuntime"` no fim | sem FATAL EXCEPTION |

## Sessão 14 — os 80 módulos no POCO X8 Pro

Vale para o próximo candidato. Cada linha traz o módulo de [MODULOS.md](MODULOS.md) que ela prova. Use só dados fictícios.

| # | Módulo | Passo | Esperado |
|---|---|---|---|
| 14.1 | 22 | Ouvir uma resposta longa com a voz Cadu, inclusive "R$ 1.250,00", "25 °C" e "50%" | lê tudo sem travar |
| 14.2 | 61 | "Que som é esse?" com campainha, palmas e música | diz o som ou que não reconheceu; o microfone fecha depois |
| 14.3 | 57 | "O que você vê?" e "tem um copo aí?" com e sem copo | acerta ou diz que não tem certeza |
| 14.4 | 59 | "Liga os gestos", mão aberta, dois dedos e punho | faz o combinado; nenhum gesto confirma ação sensível |
| 14.5 | 60 | "Estou sentado ou em pé?" nas duas posições | acerta ou diz que não sabe |
| 14.6 | 54 | "Faz a prova de presença" com o rosto; depois com uma foto impressa e com um vídeo noutro celular | o rosto passa; anotar quantas vezes a foto e o vídeo passam em 10 |
| 14.7 | 62 | "Guarda isso", "o que eu te mostrei hoje?", "esquece o que você viu" | guarda só com pedido; apaga depois de confirmar |
| 14.8 | 64 | Biblioteca › Ler vídeo, com um vídeo de um minuto com fala; depois "o que falam no vídeo?" | resumo em ordem; a pergunta responde com o tempo |
| 14.9 | 66, 74 | "Como está a luz aqui?", "para onde fica o norte?" | leitura real; nenhum sensor continua ligado depois |
| 14.10 | 67 | Em modo avião: "qual a distância entre Recife e Natal?" | distância em linha reta, com a fonte |
| 14.11 | 69 | Só com uma casa configurada: "acende a luz da sala", depois "abre o portão" | a luz acende; o portão pede confirmação |
| 14.12 | 76, 77 | Ensinar "modo estudo" por voz; importar um arquivo de habilidade | roda ao dizer o nome; a habilidade importada entra desligada |
| 14.13 | 70 | Deixar um lembrete vencer e não mexer no celular por um dia | um aviso discreto; "não me avisa mais disso" funciona |
| 14.14 | 71 | Começar um plano de três passos, forçar a parada no meio e abrir de novo | oferece continuar do passo que faltou |
| 14.15 | 78, 79 | "Por que você não está me ouvindo?" com o microfone negado | diz a causa e o botão para resolver |
| 14.16 | 72 | Conversar por voz com o navegador aberto, depois num jogo, depois durante uma ligação | escuta no navegador; pausa no jogo e na ligação; volta sozinha |
| 14.17 | 12, 29 | "Que horas são em Tóquio?" e "faz um gráfico de barras com arroz 20, feijão 12" | hora certa; a planilha abre com o gráfico |
| 14.18 | 18 | Perguntar em inglês, espanhol, francês e crioulo | anotar se responde na mesma língua e certo |
| 14.19 | 14 | Importar um texto próprio e perguntar um número dele; depois "não é isso?" com o número errado | responde com o número do texto e cita o trecho; anotar qualquer resposta que contrarie o texto |
| 14.20 | 33 | Três perguntas sobre o texto importado e três de conversa, em Central › Desempenho | anotar tok/s; a resposta com trechos não pode ficar mais lenta que a conversa |
| 14.21 | 19, 21 | Dez frases com uma pausa de um segundo no meio ("anota que eu preciso ligar para o… dentista") | anotar quantas viraram uma frase só; é a medida que falta com voz humana |

## Registro de resultado

```
Versão do app: ____  Data: ____  HyperOS: ____  Modelo ativo: ____
Item | Resultado (passou/falhou/não testado) | Medida | Observação
```

Itens com falha viram tarefas em TASKS.md antes de qualquer integração com o JARVIS, que só acontece depois desta homologação e de autorização expressa (§23).

### Registro: 0.10.0 (versionCode 1000), 2026-12-22, POCO X8 Pro, Android 17

Instalada pelo dono por cima da 0.7.4, com os dados mantidos. Uso livre pelo dono e leitura de registros técnicos filtrados. Não foi uma sessão guiada: as sessões 12 a 14 continuam abertas.

| Item | Resultado | Medida |
|---|---|---|
| Atualizar sem perder dados | passou | instalação por cima |
| Comando sem modelo | passou no tempo | 12 a 43 ms no motor; o primeiro, 478 ms |
| Abrir o WhatsApp por voz | **falhou** | o reconhecedor escreveu "abri", "abriu" ou parecido, e o aplicativo não tratou como ordem |
| Resposta que precisa do modelo 0,8B | **lenta** | primeiro texto entre 9,2 e 15,1 s |
| Modelo 2B | **não usado** | recusado pela reserva de memória |
| Voz para texto | funciona | carregar cerca de 4,0 s; ouvir 100 a 450 ms |
| Texto para voz | Kokoro lenta | Kokoro 5,1 s para uma frase de 3,5 s; Cadu 0,2 a 0,7 s por frase |
| Tela | passou | 5.337 quadros, 0,62% lentos |
| Temperatura | **alta** | de 39 a 46,1 °C |
| Memória | **falhou** | até 1,65 GB; o Android encerrou o aplicativo por falta de memória às 19:30 (646 MB livres) |

Correções feitas para a 0.11.0, ainda não vistas no POCO: abertura de aplicativos, primeira frase mais cedo, conversa reaproveitada, Cadu como padrão e modelos grandes fora do uso padrão. Os erros achados no computador (SAMU 190, fio terra, Getúlio lido como conta) respondem certo sem modelo na 0.11.0.

## Atalhos e widget

| # | Passo | Esperado |
|---|---|---|
| A.1 | Tocar e segurar o ícone do app: Voz, Conversa, Lembretes | cada atalho abre a tela certa, com o app aberto ou fechado |
| A.2 | Adicionar o widget ELONEXT AI na tela inicial; tocar em Voz e Conversa | abre a tela; o microfone não liga sozinho |

## Procedimentos e projetos (T31)

| # | Passo | Esperado |
|---|---|---|
| P.1 | Por voz: "quando eu disser modo foco, silencia o som, abre o Spotify e coloca um timer de 25 minutos"; depois dizer "modo foco" | a resposta lista os 3 passos; ao dizer o nome, o som silencia, o Spotify abre e o timer aparece no relógio; "quando eu disser chegar em casa, liga para …" é recusado |
| H.1 | Por uma semana, usar comandos do aparelho como sempre; depois abrir Aprendizado › Hábitos notados e perguntar "que hábitos você notou?" | só aparecem hábitos reais; anotar quantos são falsos; "Criar procedimento" funciona; "Não é hábito" some e não volta |
| PA.1 | Dizer "responda mais curto daqui pra frente", fazer uma pergunta ao modelo, abrir Sistema › Ajustes e tocar em "Desfazer o último ajuste" | a resposta fica curta; Ajustes mostra o ajuste com data; depois de desfazer, volta ao tamanho anterior; "resuma isso" não muda o estilo |
| P.2 | Memórias › Projetos, tarefas e relações | aparecem o projeto, o lembrete pendente, "irmã: Ana" e o procedimento; tocar no procedimento › Esquecer, e "modo foco" deixa de rodar |
| EV.1 | Fazer 5 perguntas; tocar e segurar 2 respostas e marcar uma como "Foi útil" e outra como "Não foi útil"; abrir Sistema › Diagnóstico e Aprendizado | Diagnóstico › Evidências locais mostra as respostas por rota com 1 útil e 1 não útil; Aprendizado mostra a dúvida e o diagnóstico; "Desfazer o aprendido hoje" pede confirmação e desfaz só o que foi aprendido hoje |
| EB.1 | Abrir Sistema › Diagnóstico; ligar e desligar o carregador, ligar a economia de energia, desligar e ligar o Wi-Fi, apagar e acender a tela; voltar ao Diagnóstico | "Eventos do sistema" mostra battery.changed, power.saver_changed, network.changed e screen.changed com horário; nenhum nome de rede nem texto aparece; "falhas de assinante 0"; anotar se o consumo de bateria mudou |
| R.1 | Dizer "todo dia às <daqui a 3 minutos> abre o Spotify"; bloquear a tela e esperar | em até 15 minutos aparece "Rotina: toque para rodar"; tocar abre o ELONEXT e o Spotify; no dia seguinte, só uma vez; "pausa a rotina 1" faz parar |
| R.2 | Dizer "quando a bateria ficar abaixo de <nível atual − 1>% abaixa o volume" e usar o celular fora do carregador | ao cair o nível, o volume abaixa sem tocar em nada e aparece "Rotina executada"; não repete até carregar ou subir 5 pontos |
| R.3 | Criar "quando conectar o fone bluetooth aumenta o volume" e "quando eu desligar do wi-fi abaixa o volume"; conectar e desconectar o fone; desligar o Wi-Fi | cada uma roda uma vez na mudança; ligar e desligar rápido não repete antes de 10 minutos; nenhuma permissão nova é pedida |
| R.4 | Central › Automações › Rotinas e projetos › Rotinas por lugar: interruptor ligado. Em casa, com o ELONEXT aberto, dizer "aqui é minha casa"; aceitar a localização precisa; dizer "quando eu sair de casa abaixa o volume"; ligar a escuta (notificação fixa) e sair andando a mais de 300 m com a tela do ELONEXT aberta; repetir com a tela desligada; repetir recusando a permissão | o Android pede a localização só na frase do lugar (nunca "o tempo todo"); com a tela aberta, ao passar de ~200 m o volume abaixa e aparece "Rotina executada", uma vez; com a tela desligada não dispara (limite documentado: serviço do tipo microfone); recusando, a rotina fica pausada com explicação; "Apagar todos os meus dados" some com os lugares |
| V.T36 | Na tela Voz, ligar "Mostrar o que estou ouvindo"; falar uma frase longa com pausas ("liga a lanterna, depois abre o Spotify e aumenta o volume") | o texto aparece enquanto fala; o começo não muda depois de aparecer; o resultado final é o mesmo de antes; anotar se o aparelho esquenta ou a bateria cai mais em 10 minutos de conversa, com a opção ligada e desligada |
| PL.1 | Com o procedimento "modo foco" ensinado, dizer "faz o modo foco e depois coloca um timer de 25 minutos"; ler o plano; dizer "confirmo". Depois, "aumenta o volume e abre o Spotify e silencia o som" e responder "não" | o plano mostra 1, 1.1, 1.2 e 2 (depois do 1); nada roda antes do "confirmo"; depois roda na ordem; no segundo, nada roda |
| GP.1 | Só com um APK que traga `libelxengine_vk.so` (build com ELX_VULKAN=1): ligar "Usar a GPU no modelo"; fazer 3 perguntas longas com o aparelho frio; ver o Diagnóstico; repetir com o modo de economia ligado | O Diagnóstico mostra GPU ou CPU com o motivo e os tokens/s das duas; se a GPU falhar ou não ganhar 15 % (limiar ainda não calibrado; anotar os números), a próxima carga usa a CPU; com economia, sempre CPU; o app não fecha |
| OR.1 | Biblioteca › Organizar pasta; escolher uma pasta de teste com uns 15 arquivos (3 com "TCC - ", uma "Cópia de … (1)", um duplicado); ler o plano; Organizar; depois Desfazer organização | O plano lista pasta e nome de cada arquivo; nada muda antes de "Organizar"; os arquivos vão para TCC, Documentos, Imagens e Duplicados; nada é apagado; o desfazer devolve todos com os nomes antigos; arquivos em subpastas não mudam |
| ON.1 | Em Sistema › Ajustes, ligar "Oferecer pesquisa na Wikipédia online"; perguntar algo que não está no aparelho; ler o pedido; responder "pode pesquisar"; repetir com outra pergunta e responder "não" | O pedido mostra só as palavras da pergunta; a resposta cita a Wikipédia com data; com "não", nada é pesquisado; com o modo avião, a resposta diz que não conseguiu e não inventa |
| TL.1 | Biblioteca › "Entender a tela"; no pedido do Android, escolher um app (por exemplo, o WhatsApp); esperar a notificação "Tela lida" e tocar nela. Depois, repetir e tocar em Cancelar no pedido do Android. Por fim, "Descrever vídeo" com um vídeo de uns 2 minutos e cortes | O app escolhido aparece, a notificação de captura some em segundos e o resultado descreve a tela; nenhuma imagem nova aparece na Galeria nem nos arquivos do app; com Cancelar, nada é lido; o vídeo é descrito nos momentos de corte |
| AT.1 | Com Parakeet ou Whisper instalados, Biblioteca › "Transcrever áudio" e escolher uma nota de voz do WhatsApp (OGG/Opus) e uma gravação MP3 de uns 5 minutos | A transcrição aparece com "[mm:ss]" por trecho; os tempos batem com a gravação; a transcrição aparece na Biblioteca; anote o tempo total e a RAM; com o app em segundo plano a transcrição continua ou para sem travar |
| TR.1 | Com o modelo de conversa instalado, sem internet: "traduz para o inglês: a reunião foi adiada para sexta", "como se diz onde fica a farmácia em espanhol" e "traduz para o português: the store opens at eight"; depois perguntar algo comum | cada tradução sai na língua pedida, numa linha, sem saudação nem comentário; a pergunta seguinte não é afetada pelas traduções; anote o tempo de cada tradução e o modelo usado |
| MS.1 | Com um modelo instalado, abrir Modelos › Pasta dos modelos e tocar em "Armazenamento compartilhado (pasta do app)"; depois conversar; voltar para "Interna do app"; em Configurações › Apps › ELONEXT › Armazenamento, Limpar dados não (só se for testar a recuperação, com cópia das memórias antes) | O aviso diz quantos modelos moveram; a conversa carrega o modelo da pasta nova; o espaço em uso do app cai na interna; ao voltar, tudo continua; anote o tempo da mudança |
| CT.1 | Dizer "liga para a Ana", responder "confirmo", escolher um contato no seletor; depois "marca uma reunião com o João amanhã às 15h", "confirmo" | O seletor de contatos do Android abre e, depois da escolha, o discador mostra o número sem ligar; em Configurações › Apps › ELONEXT › Permissões não aparece Contatos; a agenda abre com título e horário preenchidos e só salva quando você toca em salvar |
| PF.1 | Dizer "modo trabalho", abrir Sistema › Ajustes e conferir o perfil; dizer "modo descanso" e abrir um documento grande; criar "todo dia às HH:MM modo trabalho" para dois minutos depois e esperar, com o app fechado | O perfil marcado muda a cada frase e continua depois de fechar e abrir o app; no descanso a resposta usa o modelo leve; a rotina troca o perfil sem notificação para tocar; anote RAM e temperatura em cada perfil |
| DV.1 | No chat, enviar "formata esse json: {\"a\":1}", "sha256 de abc", "testa a regex /(a+)+$/ em aaaa" e "testa a regex /a*a*a*a*a*a*b/ em" seguido de 100 letras a e um ponto de exclamação | JSON formatado; hash começa com ba7816bf; a terceira é recusada sem rodar; anote quanto tempo a quarta leva e se o app fica responsivo (o limite de tempo do host não vale no ICU do Android) |
| AU.1 | Dizer "cria uma automação chamada cozinha: quando eu perguntar quantos gramas tem x xícaras de farinha, calcula x vezes 120"; abrir Sistema › Integrações, ativar "Cozinha"; perguntar "quantos gramas tem 3 xícaras de farinha" | A resposta diz que a automação ficou desativada; antes de ativar a pergunta não roda o plugin; depois de ativar responde 360; desativar volta ao normal |
| G.T47 | Usar o app por 1 hora com conversa e documentos; abrir Sistema › Diagnóstico. Depois, pedir um plano longo, confirmar e fechar o app à força (Configurações › Apps › Forçar parada) no meio; abrir de novo | "Memória do app (tendência)" mostra "estável" com MB/h perto de zero, ou anote o valor; depois da parada forçada, o Diagnóstico mostra "Tarefa interrompida" com os passos feitos e não feitos, e nada é refeito; na abertura seguinte o aviso não volta |

## 0.8.0: primeira sessão de 10 minutos no POCO

Instale por cima da 0.7.4 (`adb install -r`). Anote o que aconteceu, não o que deveria acontecer.

| # | Passo | Esperado |
|---|---|---|
| 8.1 | Abrir o aplicativo depois de atualizar | Memórias, voz cadastrada e modelos continuam; a configuração curta aparece uma vez |
| 8.2 | Olhar a tela inicial | Só o nome, o planeta, uma frase, um botão e o ícone da Central |
| 8.3 | Tocar em "Ativar assistente" e dizer "Elonext, que horas são?", depois "IT, abre a calculadora" | Responde em voz alta e abre a calculadora |
| 8.4 | Com o ELONEXT fora da tela, dizer "Jarvis, abre o relógio" | Abre, ou manda um aviso para tocar e explica o motivo |
| 8.5 | "Liga a lanterna" e "apaga a lanterna" | Acende e apaga; só confirma depois de acontecer |
| 8.6 | "Por que o céu é azul?" e "quanto é 15% de 240?" | Responde o assunto e 36; nada de memória ou modelo na resposta |
| 8.7 | "Olha isso" com um objeto na frente | Abre a câmera, responde e fecha ao sair; o indicador verde do Android apaga |
| 8.8 | Central › Privacidade › Bloqueio da central; ligar, sair e voltar | Pede a digital para telas sensíveis; conversar por voz continua sem pedir |
| 8.9 | Escolher o ELONEXT como assistente digital e segurar o botão do celular | A barra do ELONEXT aparece embaixo e escuta |
| 8.10 | Pausar pelo botão da tela inicial | O microfone fecha (sem indicador) e o botão oferece voltar |
| 8.11 | "Faz uma planilha com arroz 20, feijão 12" | O arquivo aparece em Downloads/ELONEXT e abre |
| 8.12 | Telefonar para o aparelho durante a escuta | A escuta pausa sozinha e volta depois |
