# Teste automático e silencioso

Um arquivo BAT que testa o ELONEXT de homologação pelo ADB do notebook, sem perguntas e sem som.

```bash
tools/homologation/automatico/montar_bat.sh <apk debug> <áudio .ogg> <pasta de saída> [IP:PORTA]
```

- **Resultado:** `aprovado`, `reprovado` ou `pendente` para cada teste, com o motivo. O que exige voz, som, senha ou reinício sai sempre como pendente.
- **Privacidade:** lê só a tela do ELONEXT. A exceção é o seletor de arquivos, no teste de voz. Não grava o conteúdo da agenda, de anotações nem de conversas, nem o IP ou o número de série.
- **Volta atrás:** devolve o volume de mídia e a rede do aplicativo no fim, mesmo com erro. Se a janela for fechada no meio, a próxima execução devolve o volume.
- **Sem internet:** corta a rede só do aplicativo de teste. O Wi-Fi do celular continua ligado.
- **Voz:** transcreve um arquivo gravado com quatro comandos sintéticos (Piper) e duas frases de pessoas do conjunto [FLEURS](https://huggingface.co/datasets/google/fleurs) (Google, CC BY 4.0). No computador, o Parakeet acertou as 6.
- **Repetir só alguns:** defina `ELX_SO` com uma expressão dos ids, como `^(M|R|V1)`.
- **Frases:** `AutomaticScriptTest` confere no computador que cada frase recebe a resposta esperada.

Ensaiado em 28/12/2026 no emulador (Android 16, PowerShell 7 em Linux): instalação já feita, silêncio e devolução do volume, telas, conversa, lembrete no Android, corte de rede, segundo plano e queda provocada. **Não ensaiado:** Windows com PowerShell 5, HyperOS e o seletor de arquivos com a voz instalada.
