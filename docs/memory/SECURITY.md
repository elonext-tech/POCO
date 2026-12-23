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
| Consumidor com defeito, em aviso ou emergência | qualquer exceção é registrada, os outros seguem e ele recebe a próxima mudança |
| Tokens da conversa em cópias antigas | cada cópia é zerada ao crescer e ao sair da memória |
| Aplicativo que aloca sem reservar | aparece só na memória disponível da próxima leitura |
| Arquivo de modelo truncado depois da conferência | o Android encerra o processo; por isso o arquivo fica em pasta privada e só é trocado por renomeação |

## Auditoria

Dois agentes que não escreveram o código revisaram o pilar em sete rodadas de controle e três de neural e segurança, mais a conferência das provas; o resumo está em `reports/memory/audit/resumo.md`. A segurança foi aprovada, e nenhum achado grave ou médio ficou aberto. Ficam registrados, todos baixos:

| Achado | Situação |
|---|---|
| S1: o hash do modelo mapeado vale no instante da conferência | o diretório precisa ser privado; o código não impede que o aplicativo indique outro |
| S3: `allocations.held()` mostra o nome de quem reservou | uso interno; não registre em log |
| N8: carga que leve mais de 2 s para ocupar a memória | uma leitura no meio dela pode ver memória livre a mais |
| N9: a cada início, a sugestão de modelos recentes ganha data nova | é só sugestão, nada é carregado |
| B8: avisos do Android limpam memória na thread principal | custo não medido em aparelho |
| B9: `keepEssential()` não alcança modelo de fala com reserva ainda em curso | depende do Voice Engine, que não existe |
| Admissão que leve mais de 10 s até abrir a sessão | deixa de contar até a sessão aparecer |
| Trabalhos simultâneos do hospedeiro sem sessão | contam só pelo maior; somá-los exigiria mudar o pilar 01 |
| Mesmo modelo em dois motores, ou arquivo carregado sem sessão | a segunda sessão só conta depois de registrada; o Neural Engine ainda confere o próprio limite |
| Espera depois de uma sessão abrir | pode levar até 30 s em nível normal |
| Mesmo objeto regravado no cache em paralelo | pode ser descartado mais de uma vez |
| Pico de memória do modelo no cadastro | só aparece se quem integra o registrar |
| B6: buffer direto pode contar no heap Java do Android | tensores e KV Cache não passam pela conferência desse heap; não provado, e a falta de memória ao alocar é contida |
| B7: a reserva volta antes da memória real | buffers e mapas dependem do coletor de lixo; a leitura do sistema pode mostrar a devolução depois; não provado |
| Limpeza das cópias antigas de tokens | conferida só por leitura do código, sem teste |
| 7 avisos de vulnerabilidade em ferramentas de desenvolvimento | nenhuma vai para o aplicativo |
