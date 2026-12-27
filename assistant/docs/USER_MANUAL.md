# Manual de utilização

ELONEXT AI é uma inteligência privada que roda no próprio aparelho. Sem internet, ela conversa, lembra, consulta seus documentos, ouve, fala e vê. Nada sai do aparelho sem uma ação sua.

## Primeiros passos
1. Abra **Modelos** e instale o pacote recomendado para o aparelho (Lite, Standard, Pro ou Ultra). A tela mostra o espaço e a RAM que cada um usa. Wi-Fi é recomendado.
2. Sem modelo, já funcionam: cálculos e conversões exatas, datas, memórias ("lembre que…"), lembretes e a biblioteca.

## Tela inicial e Central (0.8.0)
A tela inicial tem o planeta, uma frase com o estado, o botão de voz e um ícone que abre a **Central**. Tudo o que existia continua lá, em oito grupos: Assistente, Inteligência, Conhecimento, Identidade e memória, Visão, Automações, Privacidade e Sistema. A tabela abaixo descreve cada tela.

- **Falar:** toque em "Ativar assistente" e diga "Elonext", "IT" ou "Jarvis" antes do pedido. Depois da resposta a conversa fica aberta por alguns segundos, sem repetir o nome. Tocar de novo pausa o microfone.
- **Exemplos:** "abre a calculadora", "aumenta o volume", "liga a lanterna", "quanto é 15% de 240", "por que o céu é azul", "faz uma planilha com arroz 20, feijão 12", "olha isso".
- **Assistente do Android:** Central › Assistente mostra como escolher o ELONEXT como assistente digital e pôr o botão nos ajustes rápidos.
- **Proteção:** Central › Privacidade liga o bloqueio por digital ou senha do aparelho nas telas sensíveis. Conversar por voz não pede.

## Telas
| Tela | Para quê |
|---|---|
| Conversa | Perguntar por texto. O núcleo ao lado mostra o estado real: em repouso, ouvindo, processando (avança a cada etapa) ou falando. "Parar" cancela a resposta. |
| Voz | Escuta por palavra de ativação ou por toque, fala com voz neural, ensino de pronúncia e verificação opcional de locutor (nunca é senha). |
| Memórias | O que a IA lembra de você, com fonte e confiança. Corrigir, esquecer, exportar com senha (memórias, vocabulário, procedimentos, rotinas, lembretes e conhecimento) e restaurar, sem trocar o que você tem hoje. |
| Biblioteca | Importar documentos (PDF, DOCX, MD, imagens) e pacotes de conhecimento offline. As respostas citam documento e página. Imagens também podem ser descritas pela visão. |
| Modelos | Pacotes, verificação SHA-256, atualização e remoção. |
| Lembretes | Lembretes criados por voz ou texto. |
| Aprendizado | O que foi aprendido, com pausa e desfazer. Sugestões nunca rodam sozinhas. |
| Integrações | Apps que pedem acesso pela ponte (aprovar, escolher capacidades, revogar) e plugins (instalar, ativar, revogar, remover). |
| Ferramentas | Ferramentas exatas disponíveis, o risco de cada uma e as frases dos plugins ativos. |
| Diagnóstico | Aparelho, recursos, modo Gamer, motor, efeitos visuais, segurança em repouso, conferência da auditoria, proteções do Guardian e auditoria recente. |
| Ajustes | Personalidade, voz e "Apagar todos os meus dados" (mostra o que vai ser apagado e o que fica). |

## Conversas (0.6.0)
- Cada conversa fica salva e volta inteira depois de trocar o tema, girar a tela ou reiniciar.
- Botão de relógio: lista, busca e abre conversas; toque longo para renomear, exportar ou excluir. Botão +: nova conversa.
- Clipe: anexa imagem, vídeo, PDF ou documento.
- Toque longo numa resposta: copiar ou compartilhar. As fontes aparecem abaixo da resposta.
- Fatos que você conta de passagem ("meu celular é um POCO X8 Pro") são lembrados com a origem "conversa (contexto)" e podem ser corrigidos em Memórias. Senhas não são guardadas.

## Comandos do aparelho

Na conversa ou por voz: "abra o WhatsApp", "pesquise … na internet", "crie um alarme para 7 e 30", "inicie um timer de 10 minutos", "ligue para 71 9…". O ELONEXT pede ao Android pelo caminho oficial, e o resultado aparece no app do sistema (navegador, relógio, discador). Para ligar, ele pede "confirmo" e só preenche o número: a chamada começa quando você toca em ligar. Com a tela bloqueada, nada é aberto.

### Novidades desta fase

- **Vídeo**: Biblioteca › "Ler vídeo". Depois pergunte "o que falam no vídeo?" ou "o que aparece no vídeo aos 30 segundos?".
- **Câmera**: "o que você vê?", "tem uma chave aí?", "liga os gestos", "faz a prova de presença", "guarda isso".
- **Sons**: "que som é esse?".
- **Lugares e horas**: "qual a distância entre Recife e Natal?", "que horas são em Lisboa?".
- **Contas**: "qual a corrente de 220 volts em 10 ohms?", "qual a chance de tirar 6 no dado duas vezes seguidas?".
- **Gráfico**: "faz um gráfico de barras com arroz 20, feijão 12".
- **Comandos seus**: ensine com "quando eu disser modo estudo, silencia o som e abre a calculadora"; veja a lista em Central › Automações › Comandos ensinados.
- **Casa**: Central › Automações › Casa inteligente, com o endereço do Home Assistant ou do MQTT. Você libera um aparelho de cada vez.

## Segurança no uso
- Ações sensíveis pedem confirmação, e ações proibidas não são executadas.
- A IA não executa código gerado pelo modelo.
- Um app só usa a ponte depois de você aprovar, e só com as capacidades que você marcar. Revogar vale na hora.
- Se o app falhar 3 vezes em 10 minutos, ele entra em modo seguro (Diagnóstico › Sair do modo seguro).

## Jogos e bateria
Com um jogo em primeiro plano (Acesso ao uso permitido), o perfil Gamer descarrega os modelos, suspende a indexação e reduz os efeitos visuais. Depois do jogo, o perfil normal volta.

Recuperação de problemas: RECOVERY_GUIDE.md. Limitações: LIMITATIONS.md. Atualização: UPDATE_GUIDE.md.

## Procedimentos, hábitos e estilo (0.7.x)

- **Procedimentos:** "quando eu disser modo foco, silencia o som, abre o Spotify e coloca um timer de 25 minutos". Depois, diga "modo foco". "Quais são os meus procedimentos?" lista os que existem, e "esqueça o procedimento modo foco" apaga um. Ligar e mandar mensagem não entram num procedimento.
- **Entender a tela:** na Biblioteca. O Android pergunta o que compartilhar; o ELONEXT tira uma única imagem, para na hora e analisa no aparelho. A imagem não é guardada.
- **Organizar pasta:** na Biblioteca, escolha uma pasta. O ELONEXT mostra para onde cada arquivo iria (por projeto ou por tipo) e os nomes mais claros; só muda algo quando você toca em Organizar. Nada é apagado: possíveis duplicados vão para "Duplicados". "Desfazer organização" devolve tudo como estava.
- **Pesquisa na Wikipédia online:** fica desligada. Em Sistema › Ajustes você pode deixar o ELONEXT oferecer a pesquisa; mesmo assim, cada pesquisa pergunta antes e mostra as únicas palavras que sairiam do aparelho. Diga "pode pesquisar" em até 2 minutos para seguir, ou "não" para cancelar.
- **Transcrever áudio:** na Biblioteca, "Transcrever áudio", ou anexe um áudio no chat. Funciona com os modelos de voz instalados, sem internet; cada trecho sai com o tempo, e a transcrição fica guardada na Biblioteca.
- **Traduzir:** diga ou escreva "traduz para o inglês: bom dia", "como se diz obrigado em espanhol" ou "traduz eu estou com fome para o inglês". Funciona com o modelo de conversa instalado, sem internet. A tradução não usa a conversa anterior nem as memórias. O modelo pequeno ainda erra frases curtas e, às vezes, deixa o texto sem traduzir; confira antes de enviar a alguém.
- **Contatos e agenda:** "liga para a Ana" ou "manda mensagem pro João" abrem, depois do "confirmo", a lista de contatos do Android para você escolher; o discador ou a mensagem abrem com o número, e você liga ou envia. O ELONEXT não pede acesso aos seus contatos. "Marca uma reunião com o João amanhã às 15h" abre a agenda preenchida; você salva lá.
- **Perfis:** "modo trabalho" (contexto longo para documentos, sem efeitos), "modo descanso" (só modelos leves, indexa só carregando), "modo economia", "modo gamer" e "volta ao modo automático", ou em Sistema › Ajustes › Perfil de recursos. Também numa rotina: "de segunda a sexta às 9h modo trabalho" troca sozinho, sem notificação. Com o aparelho quente vale sempre o perfil térmico.
- **Rotinas:** "todo dia às 7h abre o Spotify", "de segunda a sexta às 7:30 silencia o som", "quando a bateria ficar abaixo de 20% abaixa o volume", "quando eu ligar o carregador toca música", "quando conectar o fone bluetooth aumenta o volume", "quando eu abrir um jogo silencia o som". Volume e música rodam sozinhos; abrir um aplicativo aparece numa notificação e roda quando você toca. "Quais são minhas rotinas?", "pausa a rotina 2", "ativa a rotina 2" e "apaga a rotina 2", ou toque na rotina em Memórias. Rotina por lugar não existe, porque o app não pede sua localização.
- **Hábitos:** "que hábitos você notou?" ou Aprendizado › Hábitos notados. São só sugestões: "Criar procedimento" transforma uma sequência em procedimento, e "Não é hábito" faz a sugestão sumir.
- **Avaliar respostas:** toque e segure uma resposta e escolha "Foi útil" ou "Não foi útil". Fica só no aparelho. "Não foi útil" vira uma dúvida em Aprendizado para você revisar; nada é aprendido sozinho. Sistema › Diagnóstico mostra as evidências dos últimos 30 dias, e Aprendizado mostra o diagnóstico do aprendizado, com "Desfazer o aprendido hoje". (Ainda a homologar no aparelho: HOMOLOGACAO EV.1.)
- **Estilo:** "responda mais curto", "pode ser mais formal", "sem piadas". Para voltar, diga "volte ao estilo anterior" ou use Sistema › Ajustes › Desfazer o último ajuste.
- **Projetos:** Memórias › Projetos, tarefas e relações mostra os seus projetos, lembretes pendentes, relações e procedimentos.
