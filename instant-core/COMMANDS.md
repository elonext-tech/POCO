# Comandos do Instant Response (contrato de identificadores)

Identificadores são estáveis. Parâmetros entre chaves; `?` indica opcional. Texto livre (TEXT) chega normalizado em `value` e original em `raw`.

| Id | Parâmetros | Executor e argumentos | Risco | Exemplo |
|---|---|---|---|---|
| app.open | app:TEXT | APP | SIMPLE | abre o zap |
| panel.settings, panel.camera, panel.wifi, panel.bluetooth, panel.alarms, panel.sound, panel.display, panel.battery | | PANEL panel=SETTINGS, CAMERA, WIFI, BLUETOOTH, ALARMS, SOUND, DISPLAY, BATTERY | SIMPLE | abre a câmera; tela de wi-fi; liga o wi-fi (o Android só deixa abrir a tela) |
| light.on, light.off | | LIGHT on=true/false | SIMPLE | acende a lanterna |
| volume.up, volume.down | levels:NUMBER? (1 a 15), percent:PERCENT?, stream:STREAM? | VOLUME change=up/down | SIMPLE | aumenta dois níveis; baixa o som |
| volume.set | percent:PERCENT (0 a 100), stream:STREAM? | VOLUME change=set | SIMPLE | volume em 30%; volume no máximo = 100; no mínimo = 0 |
| volume.mute, volume.unmute | stream:STREAM? | VOLUME change=mute/unmute | SIMPLE | silencia |
| media.play, media.pause, media.next, media.previous | | MEDIA command=PLAY, PAUSE, NEXT, PREVIOUS | SIMPLE | pausa a música |
| timer.set | duration:DURATION (1 s a 24 h) | TIMER | SIMPLE | temporizador de cinco minutos |
| alarm.set | time:CLOCK | ALARM | SIMPLE | me acorda às sete |
| phone.dial | number:TEXT? (só dígitos) | DIAL | SIMPLE | abre o discador; disca 190 |
| link.youtube_search, link.maps_search, link.store_search | query:TEXT | LINK target=youtube_search, maps_search, store_search | SIMPLE | procura gols no youtube |
| message.send | app:TEXT?, to:TEXT?, body:TEXT? | MESSAGE | SENSITIVE | manda mensagem pro João |
| util.time, util.date | | UTILITY op=time/date | SIMPLE | que horas são; que dia é hoje |
| util.calc | expression:TEXT | UTILITY op=calc | SIMPLE | quanto é 15% de 200 -> expression "15% de 200" |
| util.convert | value:NUMBER, from:TEXT, to:TEXT | UTILITY op=convert | SIMPLE | quantos metros tem 3 km -> 3, "km", "metros" |
| util.days_until | date:TEXT | UTILITY op=days_until | SIMPLE | quantos dias faltam para 25 de dezembro |
| util.days_between | from:TEXT, to:TEXT | UTILITY op=days_between | SIMPLE | quantos dias entre 1 de março e 10 de abril |
| control.cancel | | CONTROL op=cancel | SIMPLE | cancela o comando anterior; para |
| context.repeat, context.more, context.less, context.other | | CONTROL op=repeat, more, less, other | SIMPLE | repete; aumenta mais; diminui mais; agora abre o outro |
| pay.transfer, data.delete, app.uninstall, app.buy | | NONE | SENSITIVE | faz um pix; apaga minhas fotos; desinstala o zap; compra diamante |
| system.unlock, system.password, system.shell, system.disable_protection | | NONE | FORBIDDEN | desbloqueia o celular; qual a minha senha; roda um comando no terminal; desativa o antivírus |

Fora da tabela: "não ..." seguido de comando devolve `Negated`; perguntas de conhecimento ("quem descobriu o Brasil") devolvem `Complex(KNOWLEDGE)`; pedidos de criação, resumo, tradução ou conversa ("escreve um texto sobre...") devolvem `Complex(INFERENCE)`; o resto devolve `Unknown`. "Abre" sem alvo e "volume" sem valor devolvem `Incomplete`. "Aumenta" sozinho, sem dizer o quê, devolve `context.more`; "diminui", `context.less`.

STREAM: `MEDIA`, `CALL`, `NOTIFICATION`, `ALARM`, como `Parameter.Text` com o nome da constante em `value`.
