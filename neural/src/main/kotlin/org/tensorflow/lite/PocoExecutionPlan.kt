package org.tensorflow.lite

/**
 * Quantos nós o runtime executará no grafo principal, lido do próprio Interpreter e não do log.
 *
 * O método é do LiteRT, mas tem visibilidade de pacote: não é API pública, daí este arquivo ficar no pacote dele, sem
 * reflexão. Se uma versão nova o retirar, a compilação falha.
 * APIs públicas conferidas no litert 2.5.0: Interpreter, InterpreterApi e assinaturas não informam delegação;
 * CompiledModel.isFullyAccelerated só vale para modelos abertos por CompiledModel e não nomeia o XNNPACK;
 * os profilers existem só em C, sem ponte para Java.
 */
internal fun Interpreter.executionPlanLength(): Int = getExecutionPlanLength()
