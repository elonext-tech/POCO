package tech.elonext.ai.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.elonext.ai.design.GlbModel
import tech.elonext.ai.design.RobotState

/** The official 3D file, read by the same code the app uses. What Blender reported on re-import is the reference. */
class RobotModelTest {
    private val file = File("src/main/assets/elonext/robot.glb").readBytes()
    private val model = GlbModel.read(file)

    private val faces = mapOf(
        "IDLE" to listOf("Smile_L", "Smile_R"), "THINKING" to listOf("Think_L", "Think_R"),
        "LISTENING" to (0..6).map { "Listen_$it" }, "SPEAKING" to listOf("Smile_L", "Smile_R") + (0..4).map { "Speak_$it" },
        "EXECUTING" to listOf("Smile_L", "Smile_R") + (0..7).map { "Progress_$it" }, "SUCCESS" to listOf("Smile_L", "Smile_R", "Success"),
        "WARNING" to listOf("Think_L", "Think_R", "Warning"), "ERROR" to listOf("Error_L", "Error_R"), "SILENT" to listOf("Mute", "Silent_L", "Silent_R"))
    private val all = faces.values.flatten().toSet()

    private fun shown(clip: String, seconds: Float): Set<String> {
        val pose = FloatArray(model.nodes.size * GlbModel.STRIDE); val world = FloatArray(model.nodes.size * 16); val visible = BooleanArray(model.nodes.size)
        model.pose(model.clips[clip], seconds, pose); model.world(pose, world, visible)
        assertTrue(world.none { it.isNaN() || it.isInfinite() })
        return model.nodes.indices.filter { visible[it] }.map { model.nodes[it].name }.filter { it in all }.toSet()
    }

    @Test fun hasTheGeometryAndTheNineClips() {
        assertEquals(89, model.nodes.size)
        assertEquals(52_284, model.indices.size / 3)
        assertEquals(faces.keys, model.clips.keys)
        RobotState.values().forEach { assertTrue(it.name, model.clips.containsKey(it.clip())) }
        mapOf("IDLE" to 3.2f, "LISTENING" to 1.6f, "THINKING" to 2.4f, "SUCCESS" to 1.2f, "ERROR" to 1.35f).forEach { (n, s) -> assertEquals(s, model.clips[n]!!.seconds, 0.01f) }
        assertTrue(model.node("ELONEXT_Root") >= 0)
    }

    @Test fun neverShowsTwoFacesAtOnce() {
        for ((clip, face) in faces) for (step in 0..40) {
            val seen = shown(clip, model.clips[clip]!!.seconds * step / 40)
            assertTrue("$clip $step: $seen", face.containsAll(seen) && seen.isNotEmpty())
        }
        for ((clip, face) in faces) assertEquals(clip, face.toSet(), shown(clip, model.clips[clip]!!.seconds * 0.37f))
    }

    @Test fun anyOrderOfStatesGivesTheSameFace() {
        val order = java.util.Random(7)
        repeat(300) { val c = faces.keys.elementAt(order.nextInt(9)); assertTrue(faces[c]!!.containsAll(shown(c, order.nextFloat() * 5 - 1))) }
    }

    @Test fun anOutcomeGoesBackToTheStateInForce() {
        assertEquals(RobotState.IDLE, RobotState.SUCCESS.after(false))
        assertEquals(RobotState.SILENT, RobotState.ERROR.after(true))
        assertEquals(RobotState.ATTENTION, RobotState.ATTENTION.after(true))   // still waiting for the owner
    }

    @Test fun aDamagedFileIsRefusedAndNeverCrashes() {
        for (size in listOf(0, 10, 28, 5_000, file.size / 2, file.size - 1)) assertThrows(IllegalArgumentException::class.java) { GlbModel.read(file.copyOf(size)) }
        val order = java.util.Random(3)
        repeat(60) {   // broken anywhere: either it still reads or it is refused in words
            val b = file.clone(); repeat(20) { b[20 + order.nextInt(60_000)] = order.nextInt().toByte() }
            try { GlbModel.read(b) } catch (_: IllegalArgumentException) { }
        }
    }
}
