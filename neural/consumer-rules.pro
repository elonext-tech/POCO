# O JNI do LiteRT procura estas classes e membros por nome. As regras do próprio litert 2.5.0 cobrem só o que
# está anotado; o Interpreter clássico é mantido inteiro porque o carregamento dele usa reflexão.
-keep class org.tensorflow.lite.** { *; }
