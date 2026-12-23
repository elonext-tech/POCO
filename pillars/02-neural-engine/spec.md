# Especificação

Enviada pelo proprietário em 2026-12-23. Este arquivo resume o que vincula o trabalho; os critérios verificáveis estão em `requirements.json`.

- **Alcance:** linhas C, M, X e F. Não tocar no JARVIS antigo nem no ELONEXT de produção.
- **Continuidade:** reaproveitar a arquitetura do pilar 01 em branch isolada. A homologação física do pilar 01 continua pendente. Não falsificar aprovação nem desativar controles.
- **Tecnologias:** comparar LiteRT, XNNPACK, ONNX Runtime Mobile, llama.cpp, MNN, ncnn, Qualcomm QNN, MediaTek NeuroPilot, Vulkan, ARM NEON, Perfetto e AndroidX Benchmark; escolher o melhor equilíbrio, sem somar todas e sem serviço pago.
- **Componentes:** 25, de NE-001 a NE-025, cada um com código funcional, contrato, integração, testes, evidência, tratamento de erro, segurança e documentação.
- **Perfis:** C (baixo consumo), M (equilíbrio), X (aceleração comprovada) e F (alto desempenho dentro dos limites térmicos), definidos por capacidade real e não pelo nome.
- **APK leve:** meta futura de cerca de 15 MB. Modelos pesados e motores redundantes ficam fora do pacote. Nenhum APK comercial nesta etapa.
- **Estados:** Não iniciado, Em implementação, Implementado, Em validação, Validado e Bloqueado.
- **Não aceito:** código fictício, recurso simulado apresentado como real, teste removido para passar, aceleração sem prova ou medição inventada. O que depende de aparelho físico fica bloqueado até a homologação.
- **Proibido nesta etapa:** assinar APK, publicar release, iniciar o pilar 03 e fazer merge definitivo antes da homologação do pilar 01.

Correspondência com o painel: NOT_STARTED = Não iniciado, IN_PROGRESS = Em implementação, IMPLEMENTED = Implementado, TESTED = Em validação, VERIFIED = Validado, BLOCKED e FAILED = Bloqueado.
