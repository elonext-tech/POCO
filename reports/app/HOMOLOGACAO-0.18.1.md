# Aplicativo 0.18.1 (1801)

Um APK só, com ouvir, falar e ler dentro, sem download obrigatório. Provas de computador e de emulador estão separadas. **Nada aqui foi provado em celular:** a última instalação confirmada é a 0.13.2.

## Arquivo

| Arquivo | Tamanho | SHA-256 |
|---|---|---|
| ELONEXT-0.18.1-release-unsigned-arm64.apk (`tech.elonext.ai`) | 394.424.587 | `211c43185cb055a968e1f410a0cc358c7b5ece437357c3ab711f9fa6057d6f64` |

O APK assinado tem outra soma, mostrada pelo `ASSINAR.cmd`.

## De onde vinham os 7,12 GB

A lista de Modelos oferecia um conjunto grande. Os tamanhos são do catálogo; o que está no celular só ele mostra, em Modelos › Liberar.

| Parte do conjunto "pro" | Tamanho | Agora |
|---|---|---|
| Conversa Qwen3.5 4B | 2,74 GB | opção, nunca sozinha |
| Conversa Qwen3.5 2B e visão | 1,95 GB | opção |
| Reconhecimento Parakeet v3 int8 | 0,67 GB | trocado pelo compacto de dentro do APK |
| Reordenação de textos (BGE) | 0,59 GB | opção |
| Busca semântica | 0,33 GB | opção |
| Downloads interrompidos e cópias de retorno | variável | apagados em Liberar, com confirmação |

O aplicativo não baixa modelo sozinho. Pergunta aberta sem modelo local usa a conta NEXUS, com as regras de privacidade e cota de lá.

## Tamanho e memória

| Meta | Resultado | Situação |
|---|---|---|
| APK até 300 MB | 394 MB | não atingida |
| Armazenamento inicial até 500 MB | 485 MB no emulador, depois de instalar e abrir (466 do aplicativo, 19 de dados) | atingida; no celular pode variar com a otimização do Android |
| RAM em espera até 100 MB | 66 a 79 MB aberto e 70 MB com a tela apagada, sem escuta (emulador); com a escuta ligada, não medida | atingida só no emulador; a escuta depende da prova física |

**Por que não 300 MB.** O reconhecedor sozinho ocupa 233 MB comprimido e a voz, 87 MB. Uma versão com 3 níveis por peso cabia (174 MB), mas o erro em comandos foi de 11,2% para 21,5%. Outra, de 5 níveis (214 MB), economizava 19 MB e errava mais em português, 6,6% contra 5,1%. A regra foi preservar o reconhecimento.

**RAM.** Com a tela apagada e 10 minutos sem fala, o reconhecedor sai da memória e só o detector fica (0,6 MB de modelo). Ele começa a voltar no primeiro som de fala, então o primeiro pedido depois do silêncio demora mais. Ativo, o reconhecedor compacto usou cerca de 950 MB no computador, contra 1.350 MB declarados para o anterior.

## Reconhecimento (computador, voz humana gravada)

| Prova | Original, 653 MB | Compacto, 394 MB |
|---|---|---|
| Comandos certos, áudio original | 32/33 | 32/33 |
| Palavras erradas, 164 falas | 7,8% | 8,5% |
| Comandos com volume baixo e ruído (7 condições) | 207/231 | 203/231 |
| Acordar pelo nome, vozes sintéticas, 8 formas | 150/200 | 149/200 |
| FLEURS teste em português, 60 falas | 4,7% | 5,1% |
| FLEURS teste em inglês, 36 falas | 5,3% | 6,0% |
| FLEURS teste em espanhol, 36 falas | 3,2% | 3,5% |
| FLEURS teste em francês, 36 falas | 8,4% | 8,2% |

O compacto perde um pouco com ruído forte; os números estão acima, sem arredondar a favor.

## Voz (computador)

TITAN e NOVA compactas, ouvidas pelo próprio reconhecedor do aplicativo: 4 e 3 palavras diferentes de 50, quase todas por "8h30" no lugar de "oito e meia". Naturalidade só uma pessoa julga; falta a aprovação do proprietário.

## GHOST ONE no topo do celular

| Sistema | O que aparece |
|---|---|
| Android 16 ou mais novo com atividades ao vivo | ícone e estado na barra de status, pela interface oficial, se a pessoa permitir |
| Android 16 com a permissão desligada | notificação compacta e um botão para permitir |
| Android 8.1 a 15 | notificação compacta |

- O aplicativo pergunta ao sistema na hora; não há lista de marcas. HyperOS, One UI, ColorOS, OxygenOS e Motorola decidem como desenhar a atividade: **nenhuma foi testada**.
- Ondas acompanhando o áudio só existem dentro do aplicativo. O Android não deixa uma notificação desenhar animação própria.
- Não há janela por cima de outros aplicativos: exigiria mais uma permissão sensível e o Play Protect já bloqueou o ELONEXT antes por permissões assim.
- Um só serviço usa o microfone, o mesmo de antes.

## Provas

| Prova | Onde | Resultado |
|---|---|---|
| Núcleo, 1.119 testes | computador | 0 falhas, 22 pulados (precisam de modelos ou internet) |
| Aplicativo, 49 testes | computador | 0 falhas |
| Lint | computador | 0 erros, 38 avisos |
| Comandos humanos e vozes | computador | tabelas acima |
| Assinar com a chave errada | computador | recusado e arquivo apagado |
| Assinar com chave de teste, esquemas v2 e v3 | computador | passou |
| Atualizar da 1800 para a 1801 sem desinstalar | emulador, Android 12 | dados, ajustes e data da primeira instalação mantidos; abriu sem queda |
| Voz reconhecida dentro do APK, sem cópia nem download | emulador | "A voz já está instalada"; a pasta de modelos ficou com 17 MB |
| Carregar a voz direto do APK | emulador | abriu e sintetiza; no emulador é lento demais para medir tempo |
| Roteiro silencioso completo | emulador | silêncio, instalar por cima, dados, 3 aberturas, telas, espera e zero quedas; ajustes devolvidos. "Versão mais nova" não se aplicava: a 1801 já estava instalada |
| Modelos compactos em ARM64 | qemu, no computador | TITAN e NOVA com volume normal, TITAN entendida pelo reconhecedor; 4 falas humanas reconhecidas, 3 palavras diferentes do computador. Perfil Cortex-A710 |

## Limites

- **Voz em processador ARM com SME: risco aberto.** No qemu 8.2 com SME, a voz sai quase muda, tanto a original quanto a compacta. Sem SME sai normal. Não se sabe se o erro é do qemu ou dos núcleos SME do ONNX Runtime 1.28.2. Antes de declarar suporte a celulares topo de linha recentes com SME, ouvir a voz em um deles. O POCO X8 Pro não deve ser afetado: a família dos núcleos dele não traz SME, e a prova física confirma.

- **Queda só no emulador.** Ao pedir a voz, o ONNX Runtime ARM caía em emulador x86 com tradução: a biblioteca `cpuinfo` lê o cache L2 do processador x86 em `/sys` e acessa um ponteiro vazio, antes de abrir qualquer modelo. O endereço da queda foi localizado no código. A prova da voz foi feita com essa pasta escondida no emulador. O APK não mudou por isso.

- Aparelho físico, música junto da ilha, bateria, calor e voz real: não testados. Roteiro silencioso: `tools/homologation/silencioso.ps1`.
- Conversa livre sem internet deixou de vir junto; instala-se em Capacidades › Modelos.
- Depois de encerramento forçado, o Android não deixa o aplicativo voltar sozinho.
