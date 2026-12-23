# Segurança e privacidade

| Ameaça | Controle |
|---|---|
| Modelo adulterado ou truncado | SHA-256 e tamanho conferidos antes de cada carga; o leitor TFLite valida todo deslocamento e limite antes de usar |
| Catálogo falso | Assinatura ECDSA conferida na instalação e sempre que os bytes gravados mudam |
| Retorno a versão vulnerável | Versão igual ou anterior do catálogo, versão anterior de um modelo e mesma versão com outro conteúdo são recusadas, mesmo que o modelo tenha saído do catálogo ou a chave tenha mudado |
| Código dentro do modelo | Só o formato TFLite com operadores internos; operadores personalizados são recusados e nenhum `.so` ou `.dex` é aceito |
| Caminho fora do diretório | Nomes simples obrigatórios; link simbólico recusado |
| Interrupção durante a gravação | Arquivo temporário e troca atômica; cada modelo usa o próprio SHA-256 como nome, e o anterior atende até o novo chegar |
| Catálogo danificado | O cofre deixa de contribuir, os modelos do APK continuam e um catálogo válido pode ser instalado |
| Queda causada por driver | Marcador em disco antes do acesso; se o processo cair, o acelerador fica desativado até o sistema mudar |
| Resultado errado do acelerador | Comparação com o gabarito do interpretador oficial antes do primeiro uso; divergência, NaN ou infinito recusam o motor |
| Uso excessivo de recursos | Admissão do POCO Engine, orçamento, fila limitada, prazo e teto de threads |

## Privacidade

- O engine não abre conexão e o módulo não declara permissão.
- O diagnóstico não contém entradas, saídas, gravações nem identificadores do aparelho. Das falhas ele guarda o código e o tipo, nunca a mensagem. O histórico tem tamanho máximo e pode ser apagado com `clearDiagnostics()`.
- A leitura do log para comprovar o XNNPACK fica restrita ao próprio processo e aos segundos da abertura do modelo.
- O arquivo temporário exigido pelo `CompiledModel` fica no cache privado e é apagado logo após a abertura.

## Limites conhecidos

- Se o processo cair durante a abertura de um acelerador, o arquivo temporário do modelo fica no cache privado até o Android limpá-lo. Ele contém só o modelo.
- A assinatura protege contra terceiros, não contra um aparelho com root, que pode trocar o próprio aplicativo.
- `litert` traz o Guava 33.5.0, com o aviso GHSA-xxph-c9ww-hj94. O módulo força a 33.8.0.

A auditoria independente está em `reports/neural/audit/`.
