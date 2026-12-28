# Design System V4 e identidade oficial 1.0

Vale desde a 0.14.0. Substitui a "Titanium Edition" (planeta, azul). O app continua nativo: Android Views em Java, sem WebView, sem biblioteca 3D e sem rede para desenhar.

Fontes de verdade, ambas do proprietário:

- **Identidade oficial 1.0:** logotipo A (Assinatura), ícones C (Curva), X no ícone do aplicativo.
- **Design System V4:** telas, organização e comportamento.
- **Robô 3D 1.0:** modelo, nove animações e imagens de reserva.

| Camada | Arquivo | Prova no host |
|---|---|---|
| Cores e contraste | `intelligence-core/.../design/Palette.java` | `DesignSystemTest` |
| Navegação: abas, seções e voltar | `design/Navigation.java` | `DesignSystemTest` (nenhuma tela antiga some) |
| Estado do robô | `design/RobotState.java`, `RobotDirector.java` | `DesignSystemTest` |
| Componentes | `app/.../Ui.java` | compilação, lint, capturas |
| Modelo 3D | `design/GlbModel.java` | `RobotModelTest` |
| Robô | `app/.../RobotView.java`, `Robot3D.java` | capturas no emulador |

## Marca

- `drawable/wordmark.xml` e `wordmark_light.xml`: caminhos do SVG oficial, sem mudança de letra, proporção ou recorte. O quadro só perde a margem vazia.
- `launcher_foreground.xml` e `launcher_monochrome.xml`: o X no ícone. minSdk 27, então o ícone adaptativo cobre todos os aparelhos.
- `ic_mark.xml`: o mesmo X nas notificações.
- O robô não é ícone do sistema.

## Cores

| Papel | Escuro | Claro |
|---|---|---|
| Fundo | #111214 | #F4F2ED |
| Superfície | #25272B | #FFFFFF |
| Texto | #F4F2ED | #111214 |
| Texto secundário | #A6A8AD | #50545A |
| Ação e seleção | #FF8A24 | #A64B00 |
| Divisor | #34363A | #D3CFC6 |

O azul #426B9A é detalhe e nunca texto pequeno. O laranja fica na ação principal, na seleção e no X.

## Tipografia

Manrope 700 nos títulos, Inter 400 e 700 no resto, mono só em dado técnico. As fontes vão no APK, só com letras latinas (cerca de 300 KB). A licença OFL e os avisos estão em `assets/licenses/fontes-OFL.txt`. A mono é um recorte da IBM Plex Mono com outro nome interno, porque a licença reserva o nome "Plex".

## Ícones

Doze oficiais, grade de 24 dp e traço de 1,65 dp: início, conversa, módulos, agenda, voz, música, memória, ajustes, permissões, notas, modelos e tarefas. A aba atual usa o desenho ativo de duas cores, e também muda o rótulo e a descrição falada.

O kit não traz os demais. Eles seguem a mesma grade e o mesmo traço, como apoio, e esperam desenho oficial: voltar, seta, mais, opções, fechar, enviar, parar, buscar, anexar, câmera, trocar câmera, sino, relógio, cadeado, informação, download, som ligado e desligado, tocar, pausar, próxima, anterior, repetir, pessoa, lugar, Wi-Fi, medidor, confirmar, biblioteca, histórico e mão.

## Robô

O modelo oficial `assets/elonext/robot.glb` (1,36 MB, 52.284 triângulos, sem textura) vai no APK byte a byte igual ao do pacote. Quem desenha é o OpenGL ES 3 do próprio Android, com dois arquivos de sombreamento nossos. Não foi preciso biblioteca: o Filament resolveria o glTF, mas somaria código nativo e mais memória por um único personagem.

- **Animação por nome**, uma de cada vez. O rosto troca de uma vez; só o corpo desliza, em 180 ms.
- **Fim de um resultado:** concluído e erro tocam uma vez e o robô volta ao estado vigente. Atenção fica, porque a pergunta continua de pé. O texto do resultado permanece mais tempo, para dar para ler.
- **Onda no rosto:** as barras do clipe sobem com o volume medido. Sem medida, ficam baixas.
- **Ritmo:** até cerca de 30 quadros por segundo, menos no silencioso. Se um quadro demora, o ritmo cai; acima de 120 ms por quadro, o robô fica parado.
- **Memória:** um modelo por tela, mantido ao trocar entre Início e Modo de voz e liberado 20 s depois de sair da vista.
- **Reserva:** as nove imagens WebP do pacote aparecem durante a carga, com "remover animações", ao poupar o aparelho, sem OpenGL ES 3, com pouca memória ou se o desenho falhar duas vezes.

A luz é nossa, porque o modelo não traz luzes: segue a posição das luzes do estúdio do pacote e não fica idêntica ao render do Blender. O robô 2D anterior saiu do app e continua no histórico do Git. A aparência do 3D depende da aprovação do proprietário.

| Estado | De onde vem | Sinal ao lado do texto |
|---|---|---|
| Repouso | nada em curso | ponto |
| Escutando | microfone entregando áudio | onda azul pelo volume real |
| Pensando | pedido em análise | três pontos |
| Respondendo | resposta sendo escrita ou falada | onda; reta quando não há som |
| Executando | ferramenta em uso | arco |
| Concluído | a ferramenta confirmou | visto, uma vez |
| Atenção | espera o "confirmo" | "!", uma vez |
| Erro | falhou ou foi recusado | X, uma vez, com o motivo em texto |
| Silencioso | parado e com o som desligado | alto-falante cortado, imóvel |

Fica parado com o app em segundo plano, com "remover animações", na economia de bateria, em jogo, com o aparelho quente ou com pouca memória. O estado sempre aparece também em texto.

## Regras de tela

- Quatro abas: Início, Conversa, Módulos e Ajustes. A voz abre pelo microfone.
- Margem de 24 dp, ou 16 dp em tela de até 360 dp. Toque de pelo menos 48 dp.
- Uma ação laranja por bloco. Sem gradiente, neon, vidro ou borda luminosa.
- Nenhum dado de exemplo e nenhum controle que não funciona.
