# ELONEXT AI UNIVERSAL 0.17.0 (1700): qualquer Android compatível

De 28/12/2026, para a issue 5. **Nada aqui é homologação física.** A versão ainda não rodou em celular nenhum; cada linha diz onde foi medida. Última instalação confirmada no POCO: 0.13.2.

## Antes e depois

| Área | 0.16.0 | 0.17.0 |
|---|---|---|
| Público | texto e nome ligados ao POCO | qualquer Android 8.1+ de 64 bits; [matriz por classe](../../docs/app/APARELHOS.md) |
| Ajuste ao aparelho | orçamento de memória na hora | mais o perfil leve, equilibrado, avançado ou recuperação segura, automático e reversível |
| Abrir o microfone | um modo; se o aparelho recusasse, falhava | até cinco modos, com conversão de 48 ou 44,1 kHz para 16 kHz |
| Microfone silenciado pelo Android ou troca de fone | não percebia | percebe, avisa e guarda o ajuste de cada microfone |
| Causa de som ruim | "captação" | baixo, estourado, cortado no começo ou no fim, com ruído, silenciado |
| Entrar com Google | navegador e código | dentro do app, sem código (**sem login real ainda**) |
| Desconectar | aparelho continuava na conta | aparelho sai da conta |
| Trocar de conta | mantinha o que sincronizar | volta desligado |
| Reconhecimento reserva do Android | podia enviar som pela internet sem avisar | só no aparelho, ou depois do "sim" |
| Letra em 200% numa tela de 320 dp | nomes das abas cortados | cabem inteiros |
| Tamanho do APK | 26,4 MB | 29,1 MB (bibliotecas do login Google) |

## Voz: comparação de reconhecedores

Mesmas gravações humanas de ajuste, mesmo programa, no computador. Certo = o mesmo comando que a frase escrita daria.

| Condição | Parakeet (atual) | Qwen3-ASR 0.6B | Whisper small | Whisper base |
|---|---|---|---|---|
| Limpo | **32/33** | 29/33 | 27/33 | 18/33 |
| Ruído 20 dB | **31/33** | 27/33 | 23/33 | 14/33 |
| 10 dB | **30/33** | 27/33 | 20/33 | 9/33 |
| 5 dB | **29/33** | 19/33 | 16/33 | 6/33 |
| 0 dB | **22/33** | 13/33 | 8/33 | 6/33 |
| Palavras erradas, 164 falas | **7,8%** | 15,4% | 20,2% | 36,1% |
| Memória do processo | +1.098 MB | +1.791 MB | +967 MB | +524 MB |

**Decisão: o Parakeet continua.** Nenhum candidato foi melhor em condição alguma, então nenhum entrou no app. O Whisper base segue só no perfil leve, porque é o único bem menor; ele erra bem mais e o app diz isso na tela.

| Candidato | Licença | Decisão |
|---|---|---|
| Qwen3-ASR 0.6B INT8 | Apache-2.0 | recusado: pior e com mais memória |
| Whisper small | MIT | recusado: pior, mais lento, memória quase igual |
| Whisper turbo | MIT | não medido: maior que o small, que já não coube no orçamento |
| Vosk small pt | Apache-2.0 | não medido: vocabulário pequeno, não serve para nomes e perguntas |
| RNNoise | código BSD; origem dos pesos não comprovada aqui | não usado |
| Palavra de ativação dedicada em português | sem modelo pronto com licença clara encontrado | continua por reconhecimento de fala, opcional e desligada de fábrica |

## Voz: redução de ruído antes do Parakeet

Supressão de ruído e ganho do WebRTC aplicados às mesmas gravações, antes do reconhecimento. Comandos certos em 33:

| Condição | Sem filtro (atual) | Ruído moderado | Ruído forte | Moderado e ganho |
|---|---|---|---|---|
| Limpo | 32 | 32 | 30 | 31 |
| 20 dB | 31 | 31 | 30 | 31 |
| 10 dB | 30 | 30 | 29 | 29 |
| 5 dB | **29** | 27 | 25 | 28 |
| 0 dB | 22 | 22 | 22 | 25 |

**Decisão: nenhum filtro.** O ganho em 0 dB são 3 frases em 33, dentro do acaso, e as outras condições pioram. O supressor do próprio Android virou opção na tela de voz, desligada, para comparar no aparelho; os dois nunca se somam.

O código final repetiu exatamente os números da 0.16.0 com o Parakeet. Sozinho no computador, o reconhecimento levou 0,55 s na metade das frases e até 0,79 s em 95% delas. **Não é tempo de celular.**

## Voz: chamadas falsas

1,40 hora de leitura em português de outras pessoas (FLEURS): **0 ativações pelo nome**. Com essa duração, ainda é compatível com até cerca de 2 por hora. Música, TV e jogo não foram medidos.

Nas 164 falas, uma ação não pedida: "Qual é nome dessa música?" virou consulta à música que está tocando. É inofensiva; nenhuma ação sensível.

## Testes

| Conjunto | Resultado |
|---|---|
| Núcleo | 1.099 testes, 0 falhas, 22 pulados. Uma falha apareceu e foi corrigida: o arquivo da ponte ainda dizia 0.16.0 |
| Aplicativo e lint | 36 testes, 0 falhas; lint sem erros |
| Regras do repositório e orquestração | 30 e 43 passaram; registro válido |
| Contrato do NEXUS (`check.sh`, revisão `a44a987`) | compatível, 12 verificações |
| Entrada com Google | 5 testes com central e Google simulados |
| Segredos no Git e no APK | nenhum |
| Vulnerabilidades conhecidas no que vai no APK | 0 em 68 componentes; 7 em ferramentas de desenvolvimento |

Os 22 pulados exigem modelos grandes, conjuntos do proprietário ou a central ligada: `docs/app/TESTES_COM_MODELOS.md`. Não contam como aprovados.

## Emulador

Compilação x86_64 do mesmo código, com pequenos ajustes de texto e manifesto feitos depois. O APK arm64 entregue ainda não foi aberto em nenhum aparelho.

| Verificação | Resultado |
|---|---|
| Atualizar da 0.16.0 por cima, Android 16 | conversas, notas, memórias, vocabulário, tarefas, modelos, ajustes e conta iguais |
| Entrar com Google sem serviços do Google | explica e oferece o navegador; sem queda |
| Desconectar sem internet | a conta sai do celular; o aviso na tela não foi capturado |
| Android 8.1, 2 GB, tela de 320 dp | abre; escolheu sozinho o perfil leve e a voz de 215 MB |
| Letra em 200%, paisagem, tablet de 800 dp | sem corte nem queda; dois defeitos achados e corrigidos |

Voz, bateria, temperatura, ligação, fone, jogo e tela bloqueada não foram testados: o emulador não tem a biblioteca de voz.

## Pacotes

| Arquivo | Bytes | SHA-256 |
|---|---|---|
| `ELONEXT-Teste-0.17.0-debug-arm64.apk` | 29.051.831 | `e52b364970601de3b2a4a1e84cd2d8208f6184e86a9146eed56c2795a6f485e1` |
| `ELONEXT-0.17.0-release-unsigned-arm64.apk` | 29.039.815 | `10ee9dede33b715d97b1c379554396dcd6e52750566d05eaa349395dc7008221` |
| `ELONEXT-Homologacao-0.17.0.zip` | 28.506.425 | `36a67d7a68a3ae05196285b1ec503097b18c7964e03583bf766dd825eb5048c1` |

- O de teste tem o certificado de sempre (`05bd7cec…b999eef`) e atualiza a 0.13.2 ou mais nova sem perder dados.
- O oficial **não está assinado**. Com a chave atual: `tools/release/assinar-elonext.ps1 -Chave <arquivo da chave>`. O script recusa qualquer outra chave.
- Os dois estão alinhados para páginas de 16 KB e só têm `arm64-v8a`. Compilar de novo dá o mesmo conteúdo; muda só o número do commit gravado dentro.

## Lista única do que depende do proprietário ou do aparelho

1. **Assinar a versão oficial** com a chave atual (certificado `83d622d4…f79a5`). O arquivo entregue está sem assinatura e não instala.
2. **Cadastrar os dois aplicativos no Firebase** com SHA-1 e SHA-256, para o login Google funcionar. Teste: `tech.elonext.ai.homologacao`, SHA-1 `0d89cfeea4e74d0e4a256d14a3f1d60d8f4b9d6f`. Oficial: `tech.elonext.ai`, com os valores da chave dele. Depois, um login real.
3. **Rodar o kit no celular** e o "Teste de voz" em silêncio, com ruído e a distância. As metas de 95% e 90% continuam sem prova.
4. **Uso real:** 15 minutos de jogo, 1 hora de escuta, tela bloqueada, ligação, fone com fio e Bluetooth.
5. **Um aparelho de entrada e um intermediário** de outra marca. Sem isso, nenhuma marca além da testada pode ser anunciada como homologada.
6. **App Check:** cadastrar o Play Integrity e só depois ligar o envio da prova; continua em medição.
7. **Licenças antes de distribuir ao público:** o motor de voz inclui o espeak-ng (GPL-3.0) e o login usa bibliotecas do Google de código fechado. A combinação precisa de avaliação jurídica; no uso particular não muda nada.
8. **Merge:** só por ordem do proprietário.
