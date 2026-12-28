# Teste automático e silencioso

Um arquivo BAT que testa o ELONEXT de homologação pelo ADB do notebook, sem perguntas e sem som.

```bash
tools/homologation/automatico/montar_bat.sh <apk debug> <áudio .ogg> <pasta de saída> [IP:PORTA] [ids já corrigidos]
```

- **Resultado:** `aprovado`, `reprovado` ou `pendente` para cada teste, com o motivo. O que exige voz, som, senha ou reinício sai sempre como pendente.
- **HyperOS sem toques:** se o celular recusa `input` do ADB, o pedido entra por `TestEntry`, que só existe no APK de teste e exige a permissão DUMP (sistema e ADB). Passa pelas mesmas regras do botão Enviar. O relatório diz qual caminho foi usado; por ela, o teclado do celular não é testado.
- **Tela:** só testa com a tela acesa e desbloqueada; apagada ou bloqueada, espera.
- **Privacidade:** lê só a tela do ELONEXT. A exceção é o seletor de arquivos, no teste de voz. Não grava o conteúdo da agenda, de anotações nem de conversas, nem o IP ou o número de série.
- **Volta atrás:** devolve o volume de mídia e a rede do aplicativo no fim, mesmo com erro. Se a janela for fechada no meio, a próxima execução devolve o volume.
- **Sem internet:** corta a rede só do aplicativo de teste. O Wi-Fi do celular continua ligado.
- **Voz:** transcreve um arquivo gravado com quatro comandos sintéticos (Piper) e duas frases de pessoas do conjunto [FLEURS](https://huggingface.co/datasets/google/fleurs) (Google, CC BY 4.0). No computador, o Parakeet acertou as 6.
- **Repetir só alguns:** defina `ELX_SO` com uma expressão dos ids, como `^(M|R|V1)`.
- **Uso real:** `ELONEXT-Medir-Uso-Real-<versão>.bat`, ao lado do outro, observa por 15 minutos enquanto você joga ou deixa a tela apagada: processo, escuta ligada, calor, CPU e memória. Não toca em nada no celular e não guarda o nome dos outros aplicativos. Quem prova que a voz foi entendida é o "Teste de voz" do aplicativo.
- **Módulos:** o resumo dá estado e nota de 0 a 10 para os 30 módulos: aprovados ÷ (aprovados + reprovados), só do que rodou no aparelho. Módulo sem teste fica "nao testado", sem nota.
- **Limites escolhidos antes de medir:** 400 MB sem o modelo, bateria abaixo de 43 °C, comandos em até 500 ms (mediana do próprio aplicativo), CPU em segundo plano até 5% de um núcleo.
- **Silêncio:** não aumenta o volume e não faz toque longo, que vibra. Uma regra em `tests/policy` confere isso.
- **Frases:** `AutomaticScriptTest` confere no computador que cada frase recebe a resposta esperada.

Ensaiado em 28/12/2026 no emulador (Android 16, PowerShell 7 em Linux): instalação já feita, silêncio e devolução do volume, telas, conversa, lembrete no Android, corte de rede, segundo plano, queda provocada, aprendizado, latência, recursos e processo encerrado pelo sistema. Foi por partes, não numa rodada completa. **Não ensaiado:** Windows com PowerShell 5, HyperOS e o seletor de arquivos com a voz instalada.
