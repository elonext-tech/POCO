# ELONEXT 0.14.0 (1400): visual novo, identidade oficial e robô 3D

Candidata de teste, sem merge e sem assinatura oficial. **Ainda não rodou no POCO.** Tudo abaixo foi verificado no computador ou no emulador (Android 16, API 36, sem placa de vídeo). Tempo, quadros, memória e bateria do emulador não valem como medida do aparelho.

## O que mudou

| Pedido | O que foi feito | Onde |
|---|---|---|
| Design System V4 | quatro abas, telas novas de Modo de voz, Agenda, Música, Aplicativos, Notas e tarefas, e as demais refeitas | `app/.../*Screen.java`, `Ui.java`, `design/Navigation.java` |
| Identidade oficial | logotipo A, doze ícones C, X no ícone do app, Manrope e Inter | `res/drawable`, `res/font`, `mipmap-anydpi` |
| Robô 3D V1.0 | GLB oficial desenhado com OpenGL ES 3 do Android; nove animações por nome; imagens de reserva | `Robot3D.java`, `RobotView.java`, `design/GlbModel.java`, `assets/elonext` |
| Nove estados reais | cada estado sai do que o assistente está fazendo | `design/RobotDirector.java`, `RobotState.java` |
| Roteiro no notebook | telas novas, robô 3D (RB), leitura do resultado de voz (V1) e da latência (LT) | `tools/homologation/automatico/auto.ps1` |

Não mudaram: pacote, chave de teste, permissões, serviços, dados salvos, API da ponte, modelos e motores. No manifesto só mudou o ícone. No arquivo da ponte só mudaram a versão e o nome de um menu.

## Decisões

- **Sem biblioteca 3D.** O modelo tem 52.284 triângulos, sem textura. O desenho próprio evita código nativo novo no APK. O preço: a luz é parecida com a do estúdio, não idêntica ao render do Blender.
- **Concluído e Erro** tocam uma vez e o rosto volta ao estado vigente; o texto fica por mais tempo, para dar para ler. **Atenção** permanece, porque ainda espera resposta.
- **Onda no rosto** segue o volume medido. Sem medida, fica baixa.
- **O sinal ao lado do texto** (ponto, onda, visto) continua, como nas pranchas V4.
- **Respostas faladas começam desligadas**, salvo escolha já feita.
- **O planeta saiu**, com os ajustes dele. O robô 2D também saiu do APK; os dois continuam no histórico do Git.

## Módulos

Situações: **sem mudança** (vale o resultado anterior), **aprovado agora**, **corrigido**, **falhou**, **pendente**. "Aprovado" aqui é no emulador ou em teste automático; só o POCO homologa.

| Módulo | Situação | Evidência ou motivo |
|---|---|---|
| Marca, ícones, cores e letras | aprovado agora | capturas em `telas/`; `DesignSystemTest`, `TitaniumTokensTest` |
| Robô 3D e nove estados | aprovado agora no emulador; pendente no POCO | RB; `RobotModelTest`; troca rápida e volta à tela sem queda |
| Início, Módulos, Ajustes | aprovado agora | T1; retrato, paisagem, tela de 360 dp, letra 1,3 e tema claro |
| Rotação da tela | corrigido | em paisagem o robô empurrava o campo e o microfone para fora |
| Abertura do aplicativo | aprovado agora (A1); pendente no POCO | a reprovação física foi tela apagada, no roteiro |
| Conversa por texto | aprovado agora no emulador; pendente no POCO | V4, F1, 11, 12a, 12b |
| Lembretes | aprovado agora no emulador; pendente no POCO | H1 |
| Agenda | aprovado agora: abre e pede confirmação; leitura de eventos pendente | 11; item 10 depende da permissão |
| Notas, tarefas, listas e memória | aprovado agora | respostas e telas com os dados criados; `OrganizeTest` |
| Aplicativos e Música | tela aprovada agora; tocar música pendente | T1; nada foi tocado |
| Permissões | sem mudança nas permissões; tela aprovada agora | manifesto comparado; 28 regras de `tests/policy` |
| Modelos | tela aprovada agora; motor sem mudança; uso pendente | nenhum modelo foi baixado |
| Reconhecimento de voz por arquivo | roteiro corrigido; pendente | exige o modelo de voz, só no POCO |
| Escuta, palavra de ativação e fala | sem mudança no motor; pendente | exige microfone e som |
| Tempo de resposta (LT) | falhou no emulador; pendente no POCO | no histórico, mediana acima de 500 ms; com e sem 3D dá o mesmo, então o robô não é a causa |
| Histórico, Rotinas, Primeiro acesso | corrigido | medidas técnicas antes das ações; data em inglês; título "Refazer" no primeiro uso |
| Ponte com outros aplicativos | corrigido | o arquivo público ainda dizia 0.13.3; `IntegrationConfigTest` |
| Segundo plano (E1, E2, H2), bateria, temperatura, jogos | pendente | só o POCO mede |

## Testes desta rodada

| Comando ou ensaio | Resultado |
|---|---|
| `:assistant:intelligence-core:test` | 1.020 testes, 0 falhas, 19 pulados. A primeira execução achou 1 falha (arquivo da ponte), corrigida |
| `:app:testDebugUnitTest :app:lintDebug` | 36 testes, 0 falhas; lint passou. Depois disso só o Diagnóstico passou a recolher os dados técnicos: compilado e visto na tela |
| `python3 -m unittest discover -s tests/policy` | 28 passaram |
| `python3 -m orchestration validate` | registro válido |
| Roteiro automático no emulador, com `input` recusado como no HyperOS | aprovados S1, A1, T1 (28 telas), V4, F1, H1, 11, 12a, 12b, RB; pendente V1 (sem modelo de voz); reprovado LT |
| Robô 3D: onze trocas seguidas, sair e voltar | sem queda; volta em 2,4 s. A pausa fora da tela está no código, mas **não foi provada**: o emulador já tinha trocado o 3D pela imagem parada, por lentidão |
| Fallback | nove imagens conferidas com as animações desligadas |

Não rodou nesta rodada: o restante do roteiro no emulador (já aprovado na 0.13.3 e refeito no POCO), modo avião com o 3D e 3D no tema claro animado.

### Defeitos do roteiro corrigidos

- **V1 e LT:** a variável `$porta` apagava `$Porta`, porque o PowerShell não diferencia maiúsculas. A partir do V1, o roteiro chamava uma entrada inexistente. No POCO falharia igual.
- **H1:** reprovava quando não havia lembrete marcado antes; agora fica pendente e diz por quê.
- **`$Conhecidos`:** mesma colisão de nomes, corrigida.

### Medidas do robô no emulador, desenhando pelo processador

Primeira carga de 8,8 a 13,6 s; quando um quadro passa de 120 ms, o robô para e fica a imagem. Aplicativo com cerca de 53 MB. **Esses números não dizem nada do POCO.**

## Nota visual

Avaliação de quem fez, pelas capturas em `telas/`, com os pesos do pedido (minimalismo 25, tipografia 25, ausência de estética gamer 25, personagem 10, consistência 5, usabilidade 5, acabamento 5). Não é aprovação: quem aprova é o proprietário.

Média das 34 telas: **8,9**. Telas das pranchas (as 16 primeiras): **9,3**. Demais telas: **8,6**. Pior tela: **Aprendizado, 8,0**. 15 de 34 chegam a 9; **a meta de 9 em todas não foi atingida**. O peso do personagem só entra nas telas em que ele aparece.

| Tela | Nota | Motivo |
|---|---|---|
| Início | 9,3 | robô 3D em destaque, um campo, quatro atalhos |
| Conversa | 9,2 | limpa; "Copiar · Ações" se repete em toda resposta |
| Modo de voz | 9,3 | estado claro em texto e sinal |
| Módulos | 9,5 | lista por grupos |
| Ajustes | 9,5 | lista por grupos |
| Agenda | 9,4 | explica por que pede a permissão |
| Notas e tarefas | 9,4 |  |
| Memória | 9,4 |  |
| Aplicativos | 9,3 | ícones dos aplicativos são os originais |
| Música | 9,2 | faixa não aparece, por limite do Android |
| Modelos | 9,2 |  |
| Permissões | 9,2 | longa, mas cada acesso tem finalidade |
| Voz e fala | 9,0 | falta o título grande das outras telas |
| Aparência | 9,1 | muito vazia |
| Sobre | 9,3 |  |
| Primeiro acesso | 9,1 | três botões no primeiro passo |
| Personalidade | 8,5 | formulário comum |
| Histórico de execução | 8,1 | números técnicos em texto corrido |
| Visão | 8,5 | cinco botões soltos |
| Meus documentos | 8,7 |  |
| Pacotes de conhecimento | 8,6 |  |
| Rotinas e projetos | 8,6 | pouca orientação quando vazia |
| Comandos e ferramentas | 8,5 | lista muito longa |
| Microfone e dados | 8,9 |  |
| Bloqueio | 8,8 |  |
| Cópias de segurança | 8,9 |  |
| Aplicativos conectados | 8,9 |  |
| Diagnóstico | 8,8 | dados técnicos recolhidos nesta rodada; cinco botões |
| Aprendizado | 8,0 | muitos textos juntos |
| Pesquisa online | 8,5 | parágrafo longo |
| Controle de recursos | 8,8 |  |
| Agentes | 8,7 |  |
| Minha voz | 8,7 | sem modelo instalado, só mostra um aviso |
| Assistente do Android | 8,9 |  |

## Falta desenho oficial

- **Ícones:** o kit traz 12. Os outros 31 seguem a mesma grade e o mesmo traço, como apoio, e esperam desenho oficial: voltar, seta, mais, opções, fechar, enviar, parar, buscar, anexar, câmera, trocar câmera, sino, relógio, cadeado, informação, download, som ligado, som desligado, tocar, pausar, próxima, anterior, repetir, pessoa, lugar, Wi-Fi, medidor, confirmar, biblioteca, histórico e mão.
- **Robô 3D:** a parte de trás e o módulo direito são interpretação do pacote, e a aparência depende da sua aprovação.

## Falta no POCO

1. Instalar por cima da 0.13.2, com o Play Protect ligado, sem perder dados.
2. Robô 3D: tempo de carga, fluidez, aparência, temperatura e bateria com a tela inicial aberta.
3. Conversa por texto inteira (o HyperOS recusou a digitação na primeira rodada).
4. Repetir E1, H2 e E2, cuja aprovação foi anulada.
5. Reconhecimento de voz por arquivo, modelo local sem internet e latência.
6. Bateria fora do carregador.
7. Com você presente e som autorizado: chamar pelo nome, interromper a fala, tela bloqueada e jogo.
