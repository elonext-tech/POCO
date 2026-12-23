package com.elonext.poco.neural

import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.TensorSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TensorSpecTest {
    @Test fun `o tamanho em bytes nunca estoura`() {
        val most = TensorSpec.MAX_ELEMENTS.toInt()
        assertEquals(1 shl 30, TensorSpec("a", ElementType.FLOAT32, listOf(most)).bytes)
        assertThrows(IllegalArgumentException::class.java) { TensorSpec("a", ElementType.INT64, listOf(most)) }
        assertThrows(IllegalArgumentException::class.java) { TensorSpec("a", ElementType.INT8, listOf(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE)) }
    }
}
