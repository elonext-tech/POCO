# Android 16 (API 36), páginas de 4 KB, código `807f116`

- `instrumentation.txt`: 10 de 10 testes instrumentados.
- `logcat-homologation.txt` e os JSON: pacote minificado, 6 de 6 modelos.

O pacote minificado foi reprovado três vezes antes de passar (`tentativa-*-reprovada/`). As duas primeiras coincidiram com carga na máquina, mas a terceira falhou com o emulador quieto.

**Causa:** com menos de 3 GB de memória o prazo do pedido é de 2 s, contra 5 s na execução antiga, feita com 6 GB. A primeira abertura da biblioteca do LiteRT leva mais de 1 s neste emulador, passa da metade do prazo e ainda segura a única vaga. Enquanto ela não termina, os outros motores e modelos são recusados. Com a biblioteca já em cache, o mesmo APK passou sem nenhuma mudança.

Em um celular a abertura deve ser bem mais curta, mas isso não foi medido. O defeito está aberto no registro: a primeira abertura da biblioteca precisa ficar fora do prazo do primeiro pedido.
