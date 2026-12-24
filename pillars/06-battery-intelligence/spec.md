# Especificação do pilar 06

Pedido do proprietário de 24/12/2026: concluir os 25 componentes, 100 critérios técnicos e 10 portões do Battery Intelligence.

**Origem do texto.** A sessão que recebeu a especificação original terminou sem enviar nada ao GitHub, e o texto dela não pôde ser recuperado. Os componentes e critérios daqui foram redigidos nesta retomada, no padrão do pilar 05, e travados por hash antes da implementação. O proprietário ainda precisa conferir se correspondem ao pedido original. 8 dos 100 critérios exigem aparelho físico.

O Battery Intelligence decide quanto trabalho de IA a bateria sustenta agora. Regras fixas:

- só reduz: nunca amplia um limite dos pilares anteriores ou do Android;
- falta de leitura não é bateria cheia; estar na tomada não é carregar;
- comandos simples do pilar 03 continuam em qualquer nível;
- não liga nem desliga a economia de bateria, não pede dispensa de otimização, não usa root nem bloqueio de sono;
- nenhum consumo por componente é inventado: só vale o que o medidor da bateria informa, para o aparelho inteiro;
- número de emulador ou computador não é desempenho de aparelho.

Voz, visão, tela e rede existem só como contrato. O pilar 07 não foi iniciado.
