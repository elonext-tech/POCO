# Ambiente

Gerado por `python3 scripts/audit_env.py` em 2026-12-23T00:54:41Z. Dados completos em `reports/environment.json`. Descreve a máquina em que o script rodou; rode de novo em outra sessão.

| Ferramenta | Disponível | Versão | Caminho | Observação |
|---|---|---|---|---|
| Claude Code | sim | 2.1.356 | `/opt/node22/bin/claude` |  |
| gh | sim | 2.89.0 | `/usr/local/bin/gh` |  |
| Python | sim | 3.13.18 | `/usr/local/bin/python3` |  |
| Java | sim | 21.0.13.1 | `/usr/bin/java` |  |
| Gradle | sim | 8.14.3 | `/opt/gradle/bin/gradle` | o projeto usa o wrapper 9.9.4 |
| Kotlin | sim | 2.4.21 | `gradle/libs.versions.toml` | plugin do Gradle; versão declarada, sem kotlinc instalado |
| CMake do SDK | sim | 3.31.6 | `/opt/android-sdk/cmake/3.31.6/bin/cmake` |  |
| CMake do sistema | sim | 3.28.3 | `/usr/bin/cmake` |  |
| Android SDK | sim | — | `/opt/android-sdk` | platforms: android-36, android-37.0; build-tools: 36.0.0, 36.1.0, 37.0.0 |
| Android NDK | sim | 28.2.13676358 | `/opt/android-sdk/ndk/28.2.13676358` |  |
| adb | sim | 1.0.41 | `/opt/android-sdk/platform-tools/adb` |  |
| trace_processor (Perfetto) | não | — | — | sem ele não há análise local de traces |
| qemu-aarch64-static | sim | 8.2.2 | `/usr/bin/qemu-aarch64-static` | executa binários arm64 no host; não mede desempenho de POCO |
| Node.js | sim | 22.24.0 | `/opt/node22/bin/node` | usado para conferir o painel com Playwright |

## Aparelhos

- KVM: não; o emulador não tem aceleração de hardware.
- No adb: 0 aparelho(s) físico(s) e 1 emulador(es).
- Requisitos marcados com `needsPhysicalDevice` só podem ser homologados com um POCO físico.
- Licenças do SDK aceitas pelo sdkmanager na instalação desta sessão.

## Servidores MCP (observados em 2026-12-23)

- Serena: conectado
- Context7: conectado
- Playwright: conectado
- claude-artifacts: conectado
- plugin product-management (todos os servidores): falhou (o proxy da sessão recusou o host (403))

## Claude Code

- Plugins instalados: 57; com versão informada: pyright-lsp 1.0.0, jdtls-lsp 1.0.0, superpowers 7.1.0, meshy-3d-agent 0.6.0, product-management 1.2.0, claude-md-management 1.0.0, claude-code-setup 1.0.1, claude-security 0.13.1, code-simplifier 1.0.0, feature-dev 1.0.1, frontend-design 1.1.1, pr-review-toolkit 1.0.1; os demais não informam versão.
- Agentes do projeto (15): ai-solution-architect, delivery-coordinator, mobile-architect, mobile-auditor, mobile-engineer, poco-master, progress-registrar, quality-auditor, resource-controller, software-engineer, udp-architecture, udp-performance, udp-release, udp-security, udp-testing.
- Skills do projeto (12): android-engineer, automated-testing, checkpoint-recovery, mobile-performance, mobile-privacy-permissions, mobile-testing, performance-engineering, regression-testing, security-audit, software-architecture, supply-chain-security, token-optimization.

## Indisponível

- trace_processor (Perfetto)
