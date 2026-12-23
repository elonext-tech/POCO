# Segurança e privacidade

- Nenhuma permissão, componente ou dependência nova. O teste `MemoryPolicyTest` recusa no código: encerrar aplicativos, coleta de lixo forçada, root, comando de sistema, leitura de outros aplicativos, câmera, áudio, rede e conversão de modelo.
- O arquivo de estado fica na pasta privada sem backup, com até 4 KB: versão, hora, nível, até oito ids de modelo e se a parada foi limpa. Estado corrompido, antigo, futuro ou de outra versão é descartado.
- Depois de um reinício, os modelos anteriores são só sugestão. Nada é carregado sozinho.
- O diagnóstico fica na memória do processo e não traz o nome de quem reservou, texto de pedido nem identificador do aparelho.
- Todo modelo mapeado passa pelo tamanho e pelo SHA-256 do catálogo, no próprio mapa que será usado.
- O conteúdo do KV Cache é zerado ao sair da memória e nunca vai para o disco.

| Risco | Tratamento |
|---|---|
| Leitura ausente, antiga ou impossível tratada como memória livre | nível desconhecido, com orçamento conservador |
| Reserva esquecida | aparece em `allocations.held()` com idade; `run` devolve em erro e cancelamento |
| Consumidor com defeito na emergência | a falha é registrada e os outros seguem |
| Aplicativo que aloca sem reservar | aparece só na memória disponível da próxima leitura |
| Arquivo de modelo truncado depois da conferência | o Android encerra o processo; por isso o arquivo fica em pasta privada e só é trocado por renomeação |
