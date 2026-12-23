# Histórico de versões

## 0.1.0 (em desenvolvimento)

- POCO Engine: detecção, registro de capacidades, configuração adaptativa, política de recursos, seleção de runtime, fallback, diagnóstico e validação.
- Camada nativa com despacho dinâmico (NEON, DotProd, I8MM), sondagem Vulkan e NNAPI.
- Catálogo POCO a partir do Google Play e fontes complementares.
- Orquestração dos 20 pilares, painel e bloqueio automático de avanço.
- Correção: queda do processo ao descarregar `libneuralnetworks.so` com threads HwBinder ativas.
- Correção: 11 achados da revisão independente (`reports/audit/revisao-1.md`).
- Correção: 11 lacunas da auditoria por critério (`reports/audit/criterios.md`): leitura falha não vira valor, política lê o registro, snapshot imutável, disjuntor e registro coerentes, sonda Vulkan sem repetição após travamento, códigos `PE-GPU-003` e `PE-RUN-002` emitidos.
- Correção: lacunas da segunda rodada: versão do sistema não lida fica desconhecida, diagnóstico e seletor leem o registro, backend desativado não volta pelo perfil salvo, marcador de queda com número do processo.
- Correção: homologação física confere as 5 execuções, recusa ROM alternativa no critério do HyperOS e remove o número de série dos registros; o registro recusa evidência física de aparelho que não é POCO ou com critério reprovado.
- Correção: a repetição do diagnóstico compila o aplicativo antes de medir e declara se a mediana variou mais de 30%.
- Correção: a sonda Vulkan derrubava o aplicativo quando o driver anunciava sucesso em `vkMapMemory` com endereço não mapeado (emulador da API 30). Agora vira falha de driver.
- Correção: `scripts/repeat_sample.sh` podia contar a mesma execução duas vezes.
- Homologação física por ADB automatizada (`docs/PHYSICAL_HOMOLOGATION.md`).
