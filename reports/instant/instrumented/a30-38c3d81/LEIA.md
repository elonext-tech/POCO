# Android 11 (API 30), emulador

- Testes instrumentados: 9 de 9.
- Ensaio: 24 de 26 comandos conferidos. Os dois restantes são os de mídia, recusados com motivo porque não havia reprodutor aberto.
- `summary.json`: despacho P95 de 364,3 ms, acima do limite de 300 ms.
- `abertura.json`: 40 aberturas de tela, 0 falhas, despacho P95 de 1.045 ms. O aplicativo de medição parou na soma final porque a frase repetida sai do cache e não tem tempo de reconhecimento; a conta foi refeita com `--recover` sobre os mesmos resultados no log.

O despacho de uma tela inclui a chamada `startActivity`, que só volta depois de o sistema atender. A causa provável do atraso é o emulador sem aceleração; isso não foi isolado e só um aparelho confirma. IR-024.3 fica **não atendido** neste ambiente.
