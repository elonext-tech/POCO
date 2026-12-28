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

## Restrições para distribuição e captura

O uso comercial de Kroko PT e CAM++ fica bloqueado até comprovar os termos dos pesos na fonte e as obrigações aplicáveis à distribuição. A licença do código não resolve essa pendência. Para Supertonic 3, repassar as condições OpenRAIL-M antes da distribuição. Ver [procedência e licenças](MODELS.md).

Com entrada selecionada, a captura verifica a rota após cada leitura positiva, antes de entregar amostras. Rota ausente ou diferente encerra a sessão. O filtro recusa a entrada virtual de reprodução. A listagem dos modelos usa presença e tamanho, e a abertura pela fábrica verifica também o SHA-256. A verificação não protege contra substituição concorrente por um processo com acesso ao diretório privado.

A normalização rejeita cadastros que inserem confirmação ou apagam negação, inclusive ao recuperar o dicionário. Excesso de hipóteses não permite executar a primeira. A recusa local invalida a confirmação pendente. Esses controles não recuperam uma negação ausente de todas as hipóteses.
