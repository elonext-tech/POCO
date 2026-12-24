# Segurança e privacidade

- **Uma permissão nova:** `RECORD_AUDIO`. O aplicativo pede; o pilar só confere. Não há componente, serviço, escuta em segundo plano nem acesso à internet. O teste `VoicePolicyTest` recusa no código rede, log, reconhecimento na nuvem, contatos, shell e gravação de chamada ou de outros aplicativos.
- **O áudio vive só na memória do turno.** Não é gravado nem enviado. O texto entendido volta para quem chamou e não fica guardado.
- **Diagnóstico sem conteúdo:** só tempos, contagens e motivos. `Transcript`, `VoiceTurn`, `SpokenPhrase` e `VoicePrint` escondem o conteúdo no `toString()`.
- **Voz do Android sempre local:** uma voz que exige internet é recusada.
- **Nomes de pessoas no vocabulário** só com autorização; retirar a autorização apaga os nomes. O pilar não lê contatos.
- **Reconhecer o locutor é opcional.** Exige consentimento, fica cifrado no aparelho, pode ser apagado e nunca autoriza sozinho uma ação.
- **Modelos fora do APK**, com tamanho e SHA-256 conferidos antes de usar. O pilar não baixa nada: o aplicativo entrega o arquivo.

| Risco | Tratamento |
|---|---|
| A própria voz do ELONEXT virar comando | microfone fechado durante a resposta ou cancelador de eco; o texto é comparado com o que foi dito |
| Som gravado ou outra pessoa dar um comando | ação sensível sempre pede confirmação no Instant Response; semelhança de voz não autoriza |
| Negação perdida pelo modelo | negação em qualquer hipótese do reconhecedor impede a ação |
| Modelo trocado ou corrompido | SHA-256 diferente é recusado |
| Microfone preso | fechado em qualquer saída; tentativas com número fixo |
| Apelido que muda um comando | dicionário recusa palavra comum, palavra de comando e nome de aplicativo |
