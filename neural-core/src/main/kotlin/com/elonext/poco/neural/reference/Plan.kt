package com.elonext.poco.neural.reference

import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.GraphOperator
import com.elonext.poco.neural.contracts.ModelGraph
import com.elonext.poco.neural.contracts.OperatorPlacement
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.contracts.TensorSpec
import com.elonext.poco.neural.model.reject
import com.elonext.poco.neural.tensor.int4
import com.elonext.poco.neural.tensor.roundAway
import com.elonext.poco.neural.tensor.toFloats
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp

/**
 * Prepara a execução: converte as constantes uma vez, confere as dimensões de cada operador e reserva todos os vetores.
 * Depois disso nenhum índice depende de dados do arquivo e a execução não aloca memória por elemento.
 */
internal class Plan(private val graph: ModelGraph, private val kernel: DotKernel, private val cancel: CancelCheck) {
    private val slots = arrayOfNulls<Value>(graph.tensors.size)
    val steps: List<Step>
    val values: List<Value>

    init {
        graph.inputs.forEach(::allocate)
        steps = graph.operators.map(::prepare)
        values = slots.map { it ?: Value.NONE }
    }

    private fun spec(index: Int): TensorSpec = graph.tensors[index].spec

    private fun allocate(index: Int): Value = Value.of(spec(index).type, spec(index).elements).also { slots[index] = it }

    /** Ativação já calculada ou constante usada como operando. */
    private fun value(index: Int): Value = slots[index] ?: allocate(index).also {
        it.load(Tensor(spec(index), graph.tensors[index].data ?: reject("${spec(index).name}: sem dados")))
    }

    private fun data(index: Int): ByteBuffer = (graph.tensors[index].data ?: reject("${spec(index).name}: constante sem dados")).duplicate().order(ByteOrder.LITTLE_ENDIAN)

    private fun floatConstant(index: Int): FloatArray = slots[index]?.floats ?: Tensor(spec(index), data(index)).toFloats()
    private fun intConstant(index: Int): IntArray = IntArray(spec(index).elements).also { data(index).asIntBuffer().get(it) }

    /** Pesos de 8 bits; os de 4 bits são expandidos. */
    private fun byteConstant(index: Int): ByteArray {
        val source = data(index)
        val packed = spec(index).type == ElementType.INT4
        return ByteArray(spec(index).elements).also { out ->
            if (packed) for (i in out.indices) out[i] = int4(source.get(i shr 1), i).toByte() else source.get(out)
        }
    }

    private fun TensorSpec.scale(): Float = quantization?.scales?.first() ?: 1f
    private fun TensorSpec.zero(): Int = quantization?.zeroPoints?.first()?.also { if (it !in -128L..127L) reject("$name: ponto zero $it") }?.toInt() ?: 0
    private fun GraphOperator.option(name: String): Int = options[name]?.toInt() ?: 0
    private fun expect(condition: Boolean, op: GraphOperator) {
        if (!condition) reject("${op.code}: dimensões ou opções inconsistentes (${op.inputs.map { if (it < 0) null else spec(it).shape }} para ${op.outputs.map { spec(it).shape }})")
    }

    private fun prepare(op: GraphOperator): Step {
        val input = op.inputs[0]
        val output = op.outputs[0]
        val x = spec(input)
        val out = spec(output)
        var used = ""
        val run: () -> Unit = when (op.code) {
            "DEQUANTIZE" -> {
                expect(x.shape == out.shape, op)
                if (graph.tensors[input].data != null) {
                    slots[output] = Value(floats = Tensor(x, data(input)).toFloats())
                    used = "constante convertida na abertura";
                    {}
                } else {
                    val table = FloatArray(256) { ((it - 128 - x.zero()) * x.scale().toDouble()).toFloat() }
                    val from = value(input).b
                    val to = allocate(output).f;
                    { for (i in to.indices) to[i] = table[from[i] + 128] }
                }
            }
            "CONV_2D" -> conv(op).also { used = kernelOf(op) }
            "DEPTHWISE_CONV_2D" -> depthwise(op)
            "FULLY_CONNECTED" -> dense(op).also { used = kernelOf(op) }
            "MAX_POOL_2D", "AVERAGE_POOL_2D" -> pool(op)
            "RESHAPE" -> {
                expect(x.elements == out.elements, op)
                slots[output] = value(input); // mesma memória: nenhum operador escreve na própria entrada
                {}
            }
            "SOFTMAX" -> softmax(op)
            "RELU" -> unary(op) { it.coerceAtLeast(0.0) }
            "RELU6" -> unary(op) { it.coerceIn(0.0, 6.0) }
            "LOGISTIC" -> unary(op) { 1 / (1 + exp(-it)) }
            "QUANTIZE" -> if (x.type == ElementType.FLOAT32) {
                expect(x.shape == out.shape, op)
                val from = value(input).f
                val to = allocate(output).b
                val scale = out.scale()
                val zero = out.zero();
                { for (i in to.indices) to[i] = quantize(from[i].toDouble(), scale, zero, out.name) }
            } else {
                unary(op) { it }
            }
            "ADD", "MUL" -> binary(op)
            "MEAN" -> mean(op)
            "PAD" -> pad(op)
            else -> error("${op.code} sem implementação")
        }
        return Step(OperatorPlacement(op.code, Backend.CPU_BASIC, used), run)
    }

    private fun kernelOf(op: GraphOperator) = if (spec(op.inputs[1]).type == ElementType.FLOAT32) "" else kernel.name

    private fun quantize(value: Double, scale: Float, zero: Int, name: String): Byte {
        if (value.isNaN()) throw ArithmeticException("$name: NaN não pode ser quantizado")
        return (roundAway(value / scale) + zero).coerceIn(-128.0, 127.0).toInt().toByte()
    }

    /** Operação de um valor. Em 8 bits só existem 256 entradas: o resultado vem de uma tabela. */
    private fun unary(op: GraphOperator, function: (Double) -> Double): () -> Unit {
        val x = spec(op.inputs[0])
        val out = spec(op.outputs[0])
        expect(x.shape == out.shape, op)
        val source = value(op.inputs[0])
        val target = allocate(op.outputs[0])
        if (x.type == ElementType.FLOAT32) {
            val from = source.f
            val to = target.f
            return { for (i in to.indices) to[i] = function(from[i].toDouble()).toFloat() }
        }
        val table = ByteArray(256) { quantize(function((it - 128 - x.zero()) * x.scale().toDouble()), out.scale(), out.zero(), out.name) }
        val from = source.b
        val to = target.b
        return { for (i in to.indices) to[i] = table[from[i] + 128] }
    }

    /** Janela deslizante com as regras de preenchimento SAME e VALID do TFLite. */
    private inner class Window(op: GraphOperator, x: TensorSpec, out: TensorSpec, val kh: Int, val kw: Int) {
        val h = x.shape[1]
        val w = x.shape[2]
        val c = x.shape[3]
        val sh = op.option("stride_h")
        val sw = op.option("stride_w")
        val dh = op.options["dilation_h_factor"]?.toInt() ?: 1
        val dw = op.options["dilation_w_factor"]?.toInt() ?: 1
        val outH = out.shape[1]
        val outW = out.shape[2]
        val top: Int
        val left: Int

        init {
            expect(listOf(sh, sw, dh, dw).all { it in 1..4096 } && kh > 0 && kw > 0 && op.option("padding") in 0..1, op)
            val same = op.option("padding") == 0
            fun size(input: Int, k: Int, s: Int, d: Int): Long = if (same) (input.toLong() + s - 1) / s else (input + s - 1 - (k - 1L) * d) / s
            fun before(input: Int, output: Int, k: Int, s: Int, d: Int): Int =
                maxOf(0L, (output - 1L) * s + (k - 1L) * d + 1 - input).div(2).toInt()
            expect(size(h, kh, sh, dh) == outH.toLong() && size(w, kw, sw, dw) == outW.toLong(), op)
            top = before(h, outH, kh, sh, dh)
            left = before(w, outW, kw, sw, dw)
        }

        val pointwise = kh == 1 && kw == 1
    }

    /** Escolhe a aritmética conforme os tipos dos pesos e das ativações. */
    private fun linear(op: GraphOperator, depth: Int, units: Int, batchSize: Int): Linear {
        val weights = op.inputs[1]
        val bias = op.inputs.getOrNull(2)?.takeIf { it >= 0 }
        expect(spec(weights).elements.toLong() == depth.toLong() * units && (bias == null || spec(bias).elements == units), op)
        val x = value(op.inputs[0])
        val out = allocate(op.outputs[0])
        val bounds = Bounds(op.option("fused_activation_function"))
        if (spec(weights).type == ElementType.FLOAT32) {
            return FloatLinear(x.f, floatConstant(weights), bias?.let(::floatConstant) ?: FloatArray(units), out.f, depth, bounds, cancel)
        }
        val scales = channelScales(op, units)
        if (spec(op.inputs[0]).type == ElementType.FLOAT32) {
            return HybridLinear(x.f, byteConstant(weights), scales, bias?.let(::floatConstant) ?: FloatArray(units), out.f, depth, batchSize, bounds, kernel, cancel)
        }
        val target = spec(op.outputs[0])
        return Int8Linear(
            x.b, byteConstant(weights), bias?.let(::intConstant) ?: IntArray(units), out.b, depth, spec(op.inputs[0]).zero(), target.zero(),
            multipliers(op, scales), bounds.quantizedLow(target.scale(), target.zero()), bounds.quantizedHigh(target.scale(), target.zero()), kernel, cancel,
        )
    }

    private fun channelScales(op: GraphOperator, units: Int): FloatArray {
        val scales = spec(op.inputs[1]).quantization?.scales ?: reject("${op.code}: pesos sem escala")
        expect(scales.size == 1 || scales.size == units, op)
        return FloatArray(units) { if (scales.size == 1) scales[0] else scales[it] }
    }

    private fun multipliers(op: GraphOperator, scales: FloatArray): Array<Multiplier> {
        val input = spec(op.inputs[0]).scale().toDouble()
        val output = spec(op.outputs[0]).scale().toDouble()
        return Array(scales.size) { multiplier(input * scales[it] / output) }
    }

    private fun multiplier(real: Double): Multiplier = try {
        Multiplier(real)
    } catch (e: IllegalArgumentException) {
        reject("escala fora da faixa: ${e.message}", e)
    }

    private fun conv(op: GraphOperator): () -> Unit {
        val x = spec(op.inputs[0])
        val out = spec(op.outputs[0])
        val filter = spec(op.inputs[1]).shape
        expect(x.shape.size == 4 && out.shape.size == 4 && filter.size == 4 && filter[3] == x.shape[3] && out.shape[0] == x.shape[0] && out.shape[3] == filter[0], op)
        val win = Window(op, x, out, filter[1], filter[2])
        val batchSize = win.h * win.w * win.c
        val core = linear(op, win.kh * win.kw * win.c, filter[0], batchSize)
        val patch = core.patch()
        return {
            var target = 0
            for (n in 0 until x.shape[0]) {
                val base = core.batch(n * batchSize, batchSize)
                for (y in 0 until win.outH) for (col in 0 until win.outW) {
                    if (win.pointwise) {
                        core.apply(core.source, base + (y * win.sh * win.w + col * win.sw) * win.c, target)
                    } else {
                        gather(win, core, patch, base, y * win.sh - win.top, col * win.sw - win.left)
                        core.apply(patch, 0, target)
                    }
                    target += core.units
                }
            }
        }
    }

    /** Copia a janela para um trecho contínuo; o que cai fora da imagem vale zero. */
    private fun gather(win: Window, core: Linear, patch: Any, base: Int, y0: Int, x0: Int) {
        val inside = y0 >= 0 && x0 >= 0 && y0 + (win.kh - 1) * win.dh < win.h && x0 + (win.kw - 1) * win.dw < win.w
        if (!inside) core.clear(patch)
        val c = win.c
        for (ky in 0 until win.kh) {
            val y = y0 + ky * win.dh
            if (y < 0 || y >= win.h) continue
            val row = base + y * win.w * c
            if (inside && win.dw == 1) {
                System.arraycopy(core.source, row + x0 * c, patch, ky * win.kw * c, win.kw * c)
            } else {
                for (kx in 0 until win.kw) {
                    val x = x0 + kx * win.dw
                    if (x >= 0 && x < win.w) System.arraycopy(core.source, row + x * c, patch, (ky * win.kw + kx) * c, c)
                }
            }
        }
    }

    private fun dense(op: GraphOperator): () -> Unit {
        val x = spec(op.inputs[0])
        val out = spec(op.outputs[0])
        val weights = spec(op.inputs[1]).shape
        expect(weights.size == 2 && x.elements % weights[1] == 0, op)
        val (units, depth) = weights
        val batches = x.elements / depth
        expect(out.elements.toLong() == batches.toLong() * units, op)
        val core = linear(op, depth, units, depth)
        return { for (n in 0 until batches) core.apply(core.source, core.batch(n * depth, depth), n * units) }
    }

    private fun depthwise(op: GraphOperator): () -> Unit {
        val x = spec(op.inputs[0])
        val out = spec(op.outputs[0])
        val filter = spec(op.inputs[1]).shape
        expect(x.shape.size == 4 && out.shape.size == 4 && filter.size == 4 && filter[0] == 1 && filter[3] == out.shape[3] && out.shape[0] == x.shape[0], op)
        val channels = filter[3]
        expect(channels % x.shape[3] == 0, op)
        val multiplier = channels / x.shape[3]
        val win = Window(op, x, out, filter[1], filter[2])
        val bias = op.inputs.getOrNull(2)?.takeIf { it >= 0 }
        expect(bias == null || spec(bias).elements == channels, op)
        val source = value(op.inputs[0])
        val target = allocate(op.outputs[0])
        val bounds = Bounds(op.option("fused_activation_function"))

        // Percorre as posições da saída e, em cada uma, somente a parte da janela que cai dentro da imagem.
        val rows = { n: Int, row: Int, body: (from: Int, weight: Int) -> Unit, begin: () -> Unit, end: (Int) -> Unit ->
            for (col in 0 until win.outW) {
                begin()
                for (ky in 0 until win.kh) {
                    val iy = row * win.sh - win.top + ky * win.dh
                    if (iy < 0 || iy >= win.h) continue
                    for (kx in 0 until win.kw) {
                        val ix = col * win.sw - win.left + kx * win.dw
                        if (ix >= 0 && ix < win.w) body(((n * win.h + iy) * win.w + ix) * win.c, (ky * win.kw + kx) * channels)
                    }
                }
                end(((n * win.outH + row) * win.outW + col) * channels)
            }
        }
        val begin: () -> Unit
        val body: (Int, Int) -> Unit
        val end: (Int) -> Unit
        if (x.type == ElementType.FLOAT32) {
            // Pesos inteiros são convertidos para float: mais exato do que quantizar também a entrada.
            val weights = floatConstant(op.inputs[1])
            val offsets = bias?.let(::floatConstant) ?: FloatArray(channels)
            val from = source.f
            val to = target.f
            val sums = FloatArray(channels)
            begin = { sums.fill(0f) }
            body = { i, k -> for (o in 0 until channels) sums[o] += from[i + o / multiplier] * weights[k + o] }
            end = { at -> for (o in 0 until channels) to[at + o] = (sums[o] + offsets[o]).coerceIn(bounds.low, bounds.high) }
        } else {
            val weights = byteConstant(op.inputs[1])
            val offsets = bias?.let(::intConstant) ?: IntArray(channels)
            val scaling = multipliers(op, channelScales(op, channels))
            val from = source.b
            val to = target.b
            val inputZero = x.zero()
            val zero = out.zero()
            val low = bounds.quantizedLow(out.scale(), zero)
            val high = bounds.quantizedHigh(out.scale(), zero)
            val sums = IntArray(channels)
            begin = { offsets.copyInto(sums) }
            body = { i, k -> for (o in 0 until channels) sums[o] += (from[i + o / multiplier] - inputZero) * weights[k + o] }
            end = { at -> for (o in 0 until channels) to[at + o] = (scaling[o].apply(sums[o]) + zero).coerceIn(low, high).toByte() }
        }
        return {
            for (n in 0 until x.shape[0]) for (row in 0 until win.outH) {
                cancel.check()
                rows(n, row, body, begin, end)
            }
        }
    }

    private fun pool(op: GraphOperator): () -> Unit {
        val x = spec(op.inputs[0])
        val out = spec(op.outputs[0])
        expect(x.shape.size == 4 && out.shape.size == 4 && x.shape[0] == out.shape[0] && x.shape[3] == out.shape[3], op)
        val win = Window(op, x, out, op.option("filter_height"), op.option("filter_width"))
        val source = value(op.inputs[0])
        val target = allocate(op.outputs[0])
        val max = op.code == "MAX_POOL_2D"
        val bounds = Bounds(op.option("fused_activation_function"))
        val low = bounds.quantizedLow(out.scale(), out.zero())
        val high = bounds.quantizedHigh(out.scale(), out.zero())
        val c = win.c
        return {
            var at = 0
            for (n in 0 until x.shape[0]) for (row in 0 until win.outH) {
                cancel.check()
                val y0 = row * win.sh - win.top
                val ys = maxOf(0, y0)
                val ye = minOf(win.h, y0 + win.kh)
                for (col in 0 until win.outW) {
                    val x0 = col * win.sw - win.left
                    val xs = maxOf(0, x0)
                    val xe = minOf(win.w, x0 + win.kw)
                    val count = (ye - ys) * (xe - xs)
                    for (k in 0 until c) {
                        if (x.type == ElementType.FLOAT32) {
                            var acc = if (max) Float.NEGATIVE_INFINITY else 0f
                            for (iy in ys until ye) for (ix in xs until xe) {
                                val v = source.f[((n * win.h + iy) * win.w + ix) * c + k]
                                acc = if (max) maxOf(acc, v) else acc + v
                            }
                            target.f[at++] = (if (max) acc else acc / count).coerceIn(bounds.low, bounds.high)
                        } else {
                            var acc = if (max) -128 else 0
                            for (iy in ys until ye) for (ix in xs until xe) {
                                val v = source.b[((n * win.h + iy) * win.w + ix) * c + k].toInt()
                                acc = if (max) maxOf(acc, v) else acc + v
                            }
                            if (!max) acc = (if (acc > 0) acc + count / 2 else acc - count / 2) / count
                            target.b[at++] = acc.coerceIn(low, high).toByte()
                        }
                    }
                }
            }
        }
    }

    private fun softmax(op: GraphOperator): () -> Unit {
        val x = spec(op.inputs[0])
        val out = spec(op.outputs[0])
        expect(x.shape == out.shape && x.shape.isNotEmpty(), op)
        val beta = op.options["beta"] ?: 0.0
        val size = x.shape.last()
        val source = value(op.inputs[0])
        val target = allocate(op.outputs[0])
        val step = if (x.type == ElementType.INT8) x.scale() * beta else beta
        val scale = out.scale()
        val zero = out.zero()
        return {
            for (row in 0 until x.elements / size) {
                cancel.check()
                val base = row * size
                fun logit(i: Int): Double = source.floats?.let { it[base + i].toDouble() } ?: source.b[base + i].toDouble()
                var top = Double.NEGATIVE_INFINITY
                for (i in 0 until size) top = maxOf(top, logit(i))
                var sum = 0.0
                for (i in 0 until size) sum += exp((logit(i) - top) * step)
                for (i in 0 until size) {
                    val p = exp((logit(i) - top) * step) / sum
                    if (target.floats != null) target.floats[base + i] = p.toFloat() else target.b[base + i] = quantize(p, scale, zero, out.name)
                }
            }
        }
    }

    /** Posição de origem de cada elemento da saída, com a regra de difusão do TFLite; null quando as formas são iguais. */
    private fun broadcast(op: GraphOperator, from: List<Int>, to: List<Int>): IntArray? {
        if (from == to) return null
        expect(from.size <= to.size, op)
        val shape = List(to.size - from.size) { 1 } + from
        expect(shape.indices.all { shape[it] == to[it] || shape[it] == 1 }, op)
        return indexMap(to) { d -> if (shape[d] == 1) 0 else shape.drop(d + 1).fold(1) { a, b -> a * b } }
    }

    /** Para cada elemento de [shape], a soma das coordenadas multiplicadas pelo passo de cada dimensão. */
    private fun indexMap(shape: List<Int>, stride: (Int) -> Int): IntArray {
        val strides = IntArray(shape.size, stride)
        return IntArray(shape.fold(1) { a, b -> a * b }) { element ->
            var rest = element
            var position = 0
            for (d in shape.indices.reversed()) {
                position += rest % shape[d] * strides[d]
                rest /= shape[d]
            }
            position
        }
    }

    private fun binary(op: GraphOperator): () -> Unit {
        expect(op.inputs.size == 2, op)
        val a = spec(op.inputs[0])
        val b = spec(op.inputs[1])
        val out = spec(op.outputs[0])
        val ia = broadcast(op, a.shape, out.shape)
        val ib = broadcast(op, b.shape, out.shape)
        val left = value(op.inputs[0])
        val right = value(op.inputs[1])
        val target = allocate(op.outputs[0])
        val bounds = Bounds(op.option("fused_activation_function"))
        val add = op.code == "ADD"
        if (out.type == ElementType.FLOAT32) return {
            for (i in target.f.indices) {
                val p = left.f[ia?.get(i) ?: i]
                val q = right.f[ib?.get(i) ?: i]
                target.f[i] = (if (add) p + q else p * q).coerceIn(bounds.low, bounds.high)
            }
        }
        val za = a.zero()
        val zb = b.zero()
        val zero = out.zero()
        val low = bounds.quantizedLow(out.scale(), zero)
        val high = bounds.quantizedHigh(out.scale(), zero)
        // Na soma as duas entradas vão para uma escala comum com 20 bits de folga.
        val common = 2.0 * maxOf(a.scale(), b.scale())
        val ma = multiplier(a.scale() / common)
        val mb = multiplier(b.scale() / common)
        val mo = multiplier(if (add) common / ((1 shl 20).toDouble() * out.scale()) else a.scale().toDouble() * b.scale() / out.scale())
        return {
            for (i in target.b.indices) {
                val p = left.b[ia?.get(i) ?: i] - za
                val q = right.b[ib?.get(i) ?: i] - zb
                val raw = if (add) ma.apply(p shl 20) + mb.apply(q shl 20) else p * q
                target.b[i] = (mo.apply(raw) + zero).coerceIn(low, high).toByte()
            }
        }
    }

    private fun mean(op: GraphOperator): () -> Unit {
        val x = spec(op.inputs[0])
        val out = spec(op.outputs[0])
        val rank = x.shape.size
        val axes = intConstant(op.inputs[1]).map { if (it < 0) it + rank else it }.toSet()
        expect(axes.isNotEmpty() && axes.all { it in 0 until rank }, op)
        val kept = x.shape.mapIndexed { d, size -> if (d in axes) 1 else size }
        expect(out.shape == if (op.option("keep_dims") != 0) kept else kept.filterIndexed { d, _ -> d !in axes }, op)
        val map = indexMap(x.shape) { d -> if (d in axes) 0 else kept.drop(d + 1).fold(1) { a, b -> a * b } }
        val source = value(op.inputs[0])
        val target = allocate(op.outputs[0])
        val count = x.elements / out.elements
        val sums = DoubleArray(out.elements)
        val zero = x.zero()
        val scale = x.scale().toDouble()
        val outScale = out.scale()
        val outZero = out.zero()
        return {
            sums.fill(0.0)
            for (i in map.indices) sums[map[i]] += source.floats?.let { it[i].toDouble() } ?: (source.b[i] - zero).toDouble()
            for (i in sums.indices) {
                if (target.floats != null) target.floats[i] = (sums[i] / count).toFloat() else target.b[i] = quantize(sums[i] * scale / count, outScale, outZero, out.name)
            }
        }
    }

    private fun pad(op: GraphOperator): () -> Unit {
        val x = spec(op.inputs[0])
        val out = spec(op.outputs[0])
        val amounts = intConstant(op.inputs[1])
        val rank = x.shape.size
        expect(amounts.size == 2 * rank && out.shape.size == rank && amounts.all { it >= 0 }, op)
        expect((0 until rank).all { x.shape[it].toLong() + amounts[2 * it] + amounts[2 * it + 1] == out.shape[it].toLong() }, op)
        fun stride(d: Int) = out.shape.drop(d + 1).fold(1) { a, b -> a * b }
        val first = (0 until rank).sumOf { amounts[2 * it] * stride(it) }
        val map = indexMap(x.shape, ::stride)
        val source = value(op.inputs[0])
        val target = allocate(op.outputs[0])
        val zero = out.zero().toByte()
        return {
            if (target.floats != null) {
                target.f.fill(0f)
                for (i in map.indices) target.f[first + map[i]] = source.f[i]
            } else {
                target.b.fill(zero)
                for (i in map.indices) target.b[first + map[i]] = source.b[i]
            }
        }
    }
}
