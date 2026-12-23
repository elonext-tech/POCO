# Especificação do pilar 05

Resumo do pedido do proprietário de 23/12/2026. Os 25 componentes e os 100 critérios estão em `requirements.json`, travados por hash antes da implementação; 8 deles exigem aparelho físico.

O Smart RAM decide quanta memória a IA pode usar agora. Regras fixas:

- só reduz: nunca amplia um limite do POCO Engine, do Neural Engine, do Thermal Control ou do Android;
- falta de leitura não é memória livre, e memória virtual não é RAM física;
- comandos simples do pilar 03 continuam em qualquer nível, sem carregar modelo;
- modelo em uso nunca é descarregado;
- não encerra outros aplicativos, não usa root, não força coleta de lixo e não promete impedir o Android de encerrar o processo;
- número de emulador ou computador não é desempenho de aparelho.

Voz, visão, bateria, agentes e recuperação existem só como contrato. O pilar 06 não foi iniciado.
