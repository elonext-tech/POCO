# Especificação

Enviada pelo proprietário em 2026-12-23. Este arquivo resume o que vincula o trabalho; os critérios verificáveis estão em `requirements.json`.

- **Alcance:** linhas C, M, X e F. Não tocar no JARVIS antigo nem no ELONEXT de produção.
- **Continuidade:** branch isolada `claude/pilar-03-instant-response`, sem alterar os pilares 01 e 02 nem os critérios deles.
- **Objetivo:** comandos simples sem modelo de linguagem, offline, com pouca RAM, sem atividade contínua, sem bloquear a tela e sem pedir confirmação repetida para o que é simples.
- **Componentes:** 25, de IR-001 a IR-025.
- **Comandos obrigatórios:** 23 frases, por texto e pelo contrato preparado para o reconhecimento de voz.
- **Qualidade:** 100% dos obrigatórios, no mínimo 98% nas variações de um conjunto independente, nenhuma execução indevida nos negativos e sensíveis. Não alterar os conjuntos de avaliação para esconder erro.
- **Metas de tempo:** reconhecimento P95 até 100 ms e despacho P95 até 300 ms, nas condições homologadas. A meta de voz, até 2 segundos, depende do Voice Engine (pilar 07) e não se mede aqui.
- **Tamanho:** menos de 2 MB no pacote compilado.
- **Segurança:** nunca burlar bloqueio, acessar senha, comprar sem aprovação, enviar mensagem indevida, desativar proteção nem executar comando arbitrário do sistema.
- **Proibido nesta etapa:** assinar APK comercial, merge definitivo e iniciar o pilar 04.
