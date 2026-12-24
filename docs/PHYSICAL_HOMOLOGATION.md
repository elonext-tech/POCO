# Homologação física por ADB

Cobre os 6 critérios que nenhum emulador prova: PE-010.1, PE-015.2, PE-020.2, PG-001, PG-002 e PG-009. Roda em um computador com o POCO X8 Pro ligado por USB. Leva cerca de 25 minutos, dos quais 10 são do monitor.

## Preparar

1. No aparelho: ative as opções do desenvolvedor, **Depuração USB**, **Instalar via USB** e **Depuração USB (configurações de segurança)**. Sem as duas últimas o HyperOS pode recusar a instalação, `pm clear` e o ajuste do tempo de tela.
2. No computador: JDK 21, `ANDROID_HOME` com `platform-tools`, plataforma 37, build-tools 37.0.0, NDK 28.2.13676358 e CMake 3.31.6. No Windows, use WSL ou Git Bash.
3. Bateria acima de 50%, aparelho frio, tela desbloqueada. Não use o aparelho durante o teste: se a tela apagar ou outro aplicativo abrir, a medição do monitor é descartada.
4. `adb devices` deve mostrar o aparelho como `device`. Se aparecer `unauthorized`, aceite o aviso na tela.

## Executar

```bash
git switch claude/beautiful-cannon-i7wcnt && git pull
python3 tools/homologation/physical.py
```

Opções: `--serial` com mais de um aparelho, `--starts` (padrão 20), `--monitor-minutes` (padrão 10). `--rehearsal` aceita emulador só para ensaiar; `--skip-build` só vale no ensaio, e o código precisa estar gravado no Git.

O script compila os APKs de teste (chave de debug, sem uso comercial), instala, mede e desinstala o aplicativo de diagnóstico. O pacote `com.elonext.poco.engine.test` permanece; para removê-lo: `adb uninstall com.elonext.poco.engine.test`. Nenhum número de série é gravado.

O diagnóstico repetido compila o aplicativo antes de medir (`cmd package compile -m speed`) e desfaz isso no fim, para que os tempos de abertura valham como numa instalação comum. `diagnosis.json` informa em `repeatability` se a mediana variou mais de 30% entre as execuções.

## O que cada critério exige

| Critério | Medição | Resultado automático |
|---|---|---|
| PE-010.1 | testes instrumentados, diagnóstico e validação interna em HyperOS | PASS ou FAIL |
| PE-015.2 | diagnóstico completo em 5 processos, com variação | PASS ou FAIL |
| PG-001 | pior tempo entre as aberturas com os dados apagados, limite de 1.000 ms | PASS ou FAIL |
| PG-002 | P95 das aberturas com perfil em cache, limite de 50 ms | PASS ou FAIL |
| PG-009 | todos os demais cumpridos, GPU comprovada e identidade exata do POCO X8 Pro, sem sinal de ROM alternativa | PASS ou FAIL |
| PE-020.2 | CPU e carga estimada com o monitor ligado, por no mínimo 5 minutos, e CPU em segundo plano como linha de base | MEASURED: o critério não fixa um número, quem verifica decide |

GPU, NPU, tamanho de página e ABI reais ficam em `summary.json` e `full.json`.

No Android 11 o adb não pode ler os arquivos do aplicativo, e o procedimento para com esse aviso em `diagnosis.log`. A partir do 12 o Android libera esse acesso; no X8 Pro isso ainda não foi testado.

## Registrar

Envie `reports/physical/<codinome>/` para a branch. O script imprime os comandos `req-set` do que passou; o agente verificador confere o resumo antes de rodá-los. Resultado de emulador é recusado pelo script e pelo registro.
