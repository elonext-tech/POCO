# Tentativa 1 do pacote minificado: REPROVADO 6

`digits-cnn-fp32` passou do limite de 806 ms (TIMEOUT) e os outros cinco modelos foram recusados (ADMISSION_REFUSED) porque a inferência vencida ainda ocupava a única vaga do emulador.

No mesmo período, a máquina que hospeda o emulador compilava o pilar 03 e ligava um segundo emulador (carga 15,7 dentro do Android). A hipótese registrada é falta de processador. Ela só vale se a repetição, com a máquina livre e o mesmo APK, passar.

Correção desta nota: a carga da máquina agravou, mas não era a causa principal. Veja `../LEIA.md`.
