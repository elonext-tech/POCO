# Revisão independente 1: código e segurança

Revisor: agente sem participação na implementação, somente leitura. Base: commit a297045. Veredito original: **CHANGES_REQUIRED**.

| # | Gravidade | Achado | Correção | Teste de regressão |
|---|---|---|---|---|
| 1 | Alta | Cache mantinha CPU e ABI antigas quando o aplicativo mudava de largura | `hostRevision` (instalação e 32/64 bits) na chave | `aplicativo atualizado ou processo de outra largura refaz a deteccao` |
| 2 | Alta | HyperOS 1 virava "MIUI 816" sem as propriedades | código lido também do incremental | `V816 no incremental e HyperOS mesmo sem nenhuma propriedade` |
| 3 | Alta | Dispositivo NNAPI de tipo desconhecido podia virar NPU comprovada | só tipo ACCELERATOR; `gpu` e `default` excluídos | `onlyRealAcceleratorsCountAsNpu` |
| 4 | Alta | Registro aceitava medição de emulador como física, evidência alterada e código mudado após a auditoria | JSON com `PHYSICAL_DEVICE` obrigatório, hash reconferido, impressão das fontes na auditoria | `test_physical_requirement_needs_physical_evidence` |
| 5 | Média | Preferência do usuário perdida durante a detecção | publicação sempre reavalia | `preferencia alterada durante a deteccao vale no resultado publicado` |
| 6 | Média | Catálogo assinado não persistia e permitia versão anterior após reinício | atualização guardada e autenticada a cada abertura | `catalogo assinado sobrevive ao reinicio e nao permite voltar a versao anterior` |
| 7 | Média | Falha ao gravar o marcador virava "falha de driver" | estado anunciado preservado | `unwritableMarkerIsNotADriverFailure`, `falha que nao e do driver nao vira falha de driver` |
| 8 | Média | Qualquer aparelho físico contava como POCO na medição | exige aparelho identificado como POCO | `BoundedBenchmarkTest` |
| 9 | Média | Base de vulnerabilidades em cache nunca era atualizada | OSV sempre baixada | execução de `supply_chain.py` |
| 10 | Baixa | Dados do cache recebiam data nova de verificação | data original preservada | `dado vindo do cache mantem a data da verificacao real` |
| 11 | Baixa | Outro aplicativo podia iniciar o diagnóstico completo | atalho exige permissão DUMP | conferência no emulador |

Também apontado: PG-006 falhava (caminho da pasta gravado nas bibliotecas). Corrigido com `-ffile-prefix-map`; `scripts/reproducible.sh` compara duas pastas.

Sem defeito encontrado, por leitura: despacho contra SIGILL, JNI, liberação EGL e Vulkan, permissões do AAR, identificadores pessoais, regra R8 da ponte JNI.
