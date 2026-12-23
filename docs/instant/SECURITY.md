# Segurança e privacidade do Instant Response

## Riscos e barreiras

| Risco | Barreira |
|---|---|
| Frase parecida dispara algo sensível | Sensível e proibido só casam com palavras exatas; aproximação vale apenas para comando simples |
| Negação perdida ("não abre o WhatsApp") | A negação sobrevive à normalização e impede a ação; negação em qualquer hipótese da voz também impede |
| Mensagem, compra, pagamento ou exclusão sem querer | Mensagem pede confirmação, que mostra o destino e o texto, e só abre a composição. Se o aplicativo pedido não é suportado, nada abre. As demais não têm executor |
| Confirmação reaproveitada | Código aleatório, uso único, 20 segundos, ligado ao pedido; um pedido novo a descarta. Um "sim" ouvido com pouca certeza, ou com uma negação em qualquer ponto das hipóteses, repete a pergunta |
| Repetir algo sensível com "repete" | O contexto só guarda comandos simples |
| Link de terceiro | `SafeLink` só nasce em `DeepLinks`: https em hosts e caminhos de uma lista fechada, ou `smsto` sem número, com parâmetros codificados. O SMS vai só ao aplicativo padrão de mensagens |
| Conta usada para executar código | Gramática própria e fechada, com limite de tamanho, profundidade, valor e casas decimais |
| Outro aplicativo enviar comandos | A biblioteca não exporta componente. No aplicativo de teste, o atalho exige a permissão DUMP, só do shell |
| Aplicativo falso com rótulo de outro | O dicionário procura pelo nome do pacote antes do rótulo |
| Pacote de comandos malicioso | Não redefine comando, não toma frase de comando protegido, não abre mensagem sem confirmação e não acrescenta executor |

Senha, desbloqueio, comando de sistema e desativação de proteção são reconhecidos apenas para serem recusados.

## Permissões

Uma, normal e concedida na instalação: `com.android.alarm.permission.SET_ALARM`. Sem câmera, microfone, contatos, SMS, chamadas ou `QUERY_ALL_PACKAGES`. A lanterna usa `setTorchMode`, que não abre a câmera. O discador só é aberto com o número: quem liga é a pessoa.

O manifesto declara em `<queries>` os aplicativos com ícone na tela inicial, o mínimo para "abre X" funcionar com qualquer nome. A lista fica só em memória e não aparece no diagnóstico.

O controle de sessões de mídia usa o acesso a notificações apenas se o aplicativo tiver esse serviço e a pessoa já o tiver concedido. O pilar não pede esse acesso.

## Privacidade

Nada sai do aparelho e nada é gravado em disco. O diagnóstico guarda identificador do comando, estado, motivo e tempos: nunca a frase, o aplicativo, o número ou a resposta. Contexto e cache ficam em memória, com prazo ou tamanho máximo, e `forget()` apaga tudo.

Texto entregue a um `Specialist` passa a ser responsabilidade do pilar que o implementar.

## Limites conhecidos

- "WhatsApp aberto" significa que a tela do assistente saiu da frente logo após o pedido. Se a pessoa trocar de tela no mesmo segundo e meio, a frase pode estar errada.
- Com só o WhatsApp Business instalado, a mensagem usa o Business, mas "abre o WhatsApp" responde que ele não está instalado.
- Frase em mais de uma oração ("no dia que chover, me acorda às sete") não é compreendida por inteiro: alarme, temporizador, discador e busca perguntam antes. Aplicativo, tela, lanterna, volume e mídia ainda podem agir: "o médico avisou: aumenta o volume" aumenta. Correções fora da lista ("abre o zap, ops, o insta") e adiamentos incomuns ("liga a lanterna, faz mais tarde") ainda executam a primeira parte. Frases curtas como "a música continua" e "precisava da câmera" também agem. Risco de baixo dano, pendente de aceite do proprietário.
- Um pedido de voz com 20 hipóteses hostis de centenas de vírgulas levou cerca de 1,5 s em um computador e não pode ser cancelado no meio. Um reconhecedor real não produz isso; não foi medido em celular.
- O diagnóstico pedido com o assistente fora da tela mostra telas e aplicativos como indisponíveis, porque naquele momento o Android os bloqueia.
- Wi-Fi e Bluetooth: o Android não deixa um aplicativo comum ligar ou desligar. O comando abre a tela e responde que falta a pessoa.
- Cancelar não fecha o que o Android já abriu; a resposta diz isso.
- Um aplicativo fora do dicionário é aberto pelo nome que ele mesmo declara, que pode ser imitado.
- O mesmo identificador é recusado entre os últimos 256 pedidos.
- Quem integra não deve registrar em log a resposta nem o texto do pedido: os tipos do pilar escondem esses valores no próprio `toString`, mas a resposta pode repetir a mensagem ditada.
