# Régua da auditoria Premium 9.5

Escrita em 29/12/2026, antes do resultado das correções. Meta do proprietário: média de 9,5 ou mais e nenhuma das 17 áreas abaixo de 9.

**Quem audita:** agentes que não implementaram nada desta operação, só com leitura. Quem corrigiu não dá nota.

## Como a nota é dada

| Nota | O que precisa existir |
|---|---|
| até 6 | funciona em parte; falta função essencial ou há defeito que impede o uso |
| 7 | funciona no caminho principal, com teste automático; há defeitos conhecidos |
| 8 | sem defeito grave conhecido; casos ruins testados (sem rede, sem espaço, permissão negada, versão antiga) |
| 9 | tudo do 8, mais prova no ambiente real da área e nenhuma pendência alta aberta |
| 10 | tudo do 9, mais medição repetida que mostra folga sobre a meta |

**Ambiente real** é o celular para as áreas do Android, um computador com Windows para o Windows, e o endereço publicado para o site e a NEXUS. Teste em computador, simulação e emulador contam até 8,5: não provam o ambiente real. Função nunca aberta fora de teste automático conta até 8.

O auditor escreve em cada nota a evidência (arquivo:linha, comando, execução do Actions ou captura) e o que falta para o 9. Sem evidência, não há nota. Teste pulado não conta.

## Áreas e nota anterior

| Área | Antes | Ambiente real |
|---|---|---|
| Windows | 4 | computador com Windows |
| Desempenho | 4,5 | celular |
| Segundo plano | 4,5 | celular |
| Armazenamento | 5 | celular |
| Atualizações | 5 | celular |
| Compatibilidade Android | 5 | celulares de mais de um fabricante |
| Voz | 5,5 | celular |
| Naturalidade | 5,5 | celular |
| Animações | 5,5 | celular |
| Inteligência | 6 | celular ou central publicada |
| Comandos | 6 | celular |
| Design | 7 | celular, Windows e site |
| Site | 7 | endereço publicado |
| NEXUS | 7 | endereço publicado |
| Privacidade | 7 | revisão independente do código |
| Código | 7 | revisão independente do código |
| Segurança | 7,5 | revisão independente do código e do endereço publicado |

Média anterior: 5,8.
