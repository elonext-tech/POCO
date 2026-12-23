package com.elonext.poco.engine.platform

import android.app.ActivityManager
import android.content.Context
import android.content.pm.FeatureInfo
import android.content.pm.PackageManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.GLES31
import com.elonext.poco.core.contracts.CrashSentinel
import com.elonext.poco.core.contracts.GpuProvider
import com.elonext.poco.core.contracts.GpuReading
import com.elonext.poco.core.contracts.GraphicsApi
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.engine.nativelayer.NativeBridge
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class GraphicsProvider(private val context: Context, private val sentinel: CrashSentinel) : GpuProvider {

    override fun announced(): GpuReading {
        val config = context.getSystemService(ActivityManager::class.java).deviceConfigurationInfo
        val gles = if (config.reqGlEsVersion == 0) GraphicsApi(GLES, GraphicsStage.UNKNOWN)
        else GraphicsApi(GLES, GraphicsStage.ANNOUNCED, "${config.reqGlEsVersion shr 16}.${config.reqGlEsVersion and 0xffff}", detail = "ConfigurationInfo")
        return GpuReading(gles, vulkanAnnounced())
    }

    private fun vulkanAnnounced(): GraphicsApi {
        // Alguns sistemas devolvem null apesar da anotação da plataforma.
        val features: Array<out FeatureInfo> = (context.packageManager.systemAvailableFeatures as Array<FeatureInfo>?).orEmpty()
        val version = features.version(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION)
            ?: return GraphicsApi(VULKAN, GraphicsStage.UNAVAILABLE, detail = "PackageManager não anuncia Vulkan")
        val level = features.version(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
        val compute = features.version(PackageManager.FEATURE_VULKAN_HARDWARE_COMPUTE)
        return GraphicsApi(
            VULKAN, GraphicsStage.ANNOUNCED, vulkanVersion(version),
            limits = listOfNotNull(level?.let { "hardwareLevel" to it.toLong() }, compute?.let { "computeLevel" to it.toLong() }).toMap(),
            detail = "PackageManager",
        )
    }

    private fun Array<out FeatureInfo>.version(name: String): Int? = firstOrNull { it.name == name }?.version

    override fun diagnose(): GpuReading {
        val base = announced()
        val gl = guarded("gles", GLES, base.openGlEs) { GlesProbe().use { it.run() } }
        val vk = guarded("vulkan", VULKAN, base.vulkan) { vulkan(base.vulkan) }
        return GpuReading(
            openGlEs = gl.api, vulkan = vk.api,
            renderer = gl.renderer ?: vk.renderer, vendor = gl.vendor ?: vk.vendor, driver = gl.driver ?: vk.driver,
        )
    }

    /** Uma queda anterior no mesmo build bloqueia nova tentativa: driver defeituoso não derruba o app duas vezes. */
    private fun guarded(key: String, name: String, announced: GraphicsApi, block: () -> ProbeResult): ProbeResult {
        if (announced.stage == GraphicsStage.UNAVAILABLE) return ProbeResult(announced)
        if (sentinel.crashedBefore("gpu-$key")) {
            return ProbeResult(GraphicsApi(name, GraphicsStage.DRIVER_FAILURE, announced.version, detail = "queda anterior registrada", previousCrash = true))
        }
        return try {
            sentinel.guard("gpu-$key", block)
        } catch (e: RuntimeException) {
            ProbeResult(GraphicsApi(name, GraphicsStage.DRIVER_FAILURE, announced.version, detail = e.toString().take(160)))
        } catch (_: IOException) {
            // O marcador de queda não pôde ser gravado: nada foi executado, e isso não é falha do driver.
            ProbeResult(announced.copy(detail = "teste não executado: marcador de proteção indisponível"))
        } catch (e: LinkageError) {
            ProbeResult(announced.copy(detail = "biblioteca nativa indisponível"))
        }
    }

    private fun vulkan(announced: GraphicsApi): ProbeResult {
        val values = NativeBridge.requireLoaded().nVulkan(true).orEmpty().lineSequence()
            .mapNotNull { line -> line.indexOf('=').takeIf { it > 0 }?.let { line.take(it) to line.substring(it + 1) } }.toMap()
        val stage = GraphicsStage.entries.firstOrNull { it.name == values["stage"] } ?: GraphicsStage.DRIVER_FAILURE
        return ProbeResult(
            GraphicsApi(
                VULKAN, stage, values["apiVersion"] ?: values["version"] ?: announced.version,
                extensions = values.list("ext"), formats = values.list("formats"),
                limits = values.filterKeys { it.startsWith("max") }.mapNotNull { (k, v) -> v.toLongOrNull()?.let { k to it } }.toMap(),
                detail = values["detail"].orEmpty(),
            ),
            renderer = values["device"], vendor = values["vendorID"], driver = values["driverVersion"],
        )
    }

    private fun Map<String, String>.list(key: String) = this[key].orEmpty().split(',').filter { it.isNotBlank() }

    internal class ProbeResult(val api: GraphicsApi, val renderer: String? = null, val vendor: String? = null, val driver: String? = null)

    /** Contexto EGL em pbuffer 1x1: consulta, limpa, lê um pixel e libera tudo em [close]. */
    private class GlesProbe : AutoCloseable {
        private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var context: EGLContext = EGL14.EGL_NO_CONTEXT
        private var surface: EGLSurface = EGL14.EGL_NO_SURFACE

        fun run(): ProbeResult {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, version, 0, version, 1)) return failed("eglInitialize")
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            val attributes = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE,
            )
            if (!EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) || count[0] == 0) return failed("eglChooseConfig")
            context = listOf(3, 2).firstNotNullOfOrNull { major ->
                EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, major, EGL14.EGL_NONE), 0)
                    ?.takeIf { it != EGL14.EGL_NO_CONTEXT }
            } ?: return failed("eglCreateContext")
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
                ?: EGL14.EGL_NO_SURFACE
            if (surface == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(display, surface, surface, context)) return failed("eglMakeCurrent")
            return query()
        }

        private fun query(): ProbeResult {
            val driver = GLES20.glGetString(GLES20.GL_VERSION).orEmpty()
            val number = Regex("OpenGL ES (\\d+)\\.(\\d+)").find(driver)
            val major = number?.groupValues?.get(1)?.toInt() ?: 2
            val minor = number?.groupValues?.get(2)?.toInt() ?: 0
            GLES20.glClearColor(1f, 0f, 1f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            val pixel = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, 1, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixel)
            val error = GLES20.glGetError()
            val verified = error == GLES20.GL_NO_ERROR && pixel[0] == (-1).toByte() && pixel[1] == 0.toByte() && pixel[2] == (-1).toByte()
            val limits = buildMap {
                put("maxTextureSize", int(GLES20.GL_MAX_TEXTURE_SIZE))
                if (major > 3 || (major == 3 && minor >= 1)) {
                    put("maxComputeWorkGroupInvocations", int(GLES31.GL_MAX_COMPUTE_WORK_GROUP_INVOCATIONS))
                    put("maxComputeSharedMemorySize", int(GLES31.GL_MAX_COMPUTE_SHARED_MEMORY_SIZE))
                    put("maxShaderStorageBlockSize", int(GLES31.GL_MAX_SHADER_STORAGE_BLOCK_SIZE))
                }
            }
            val api = GraphicsApi(
                GLES, if (verified) GraphicsStage.OPERATION_VERIFIED else GraphicsStage.DRIVER_FAILURE, "$major.$minor",
                extensions = extensions(major).filter { e -> RELEVANT.any(e::contains) }.sorted(), limits = limits,
                formats = if (major >= 3) listOf("RGBA8", "RGBA16F", "ETC2") else listOf("RGBA8"),
                detail = if (verified) "glClear/glReadPixels conferidos" else "leitura divergente, glError=$error",
            )
            return ProbeResult(api, GLES20.glGetString(GLES20.GL_RENDERER), GLES20.glGetString(GLES20.GL_VENDOR), driver)
        }

        private fun extensions(major: Int): List<String> {
            if (major < 3) return GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty().split(' ')
            return (0 until int(GLES30.GL_NUM_EXTENSIONS).toInt()).mapNotNull { GLES30.glGetStringi(GLES20.GL_EXTENSIONS, it) }
        }

        private fun int(name: Int): Long = IntArray(1).also { GLES20.glGetIntegerv(name, it, 0) }[0].toLong()

        private fun failed(step: String) =
            ProbeResult(GraphicsApi(GLES, GraphicsStage.DRIVER_FAILURE, detail = "$step erro 0x${Integer.toHexString(EGL14.eglGetError())}"))

        override fun close() {
            if (display == EGL14.EGL_NO_DISPLAY) return
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
            // eglTerminate é deliberadamente omitido: o display padrão é compartilhado com a interface do app.
            display = EGL14.EGL_NO_DISPLAY
        }
    }

    internal companion object {
        const val GLES = "OpenGL ES"
        const val VULKAN = "Vulkan"
        val RELEVANT = listOf("astc", "half_float", "shader_framebuffer", "cooperative", "arm_shader_core", "QCOM_", "compute", "EGL_image")
        fun vulkanVersion(v: Int): String = "${v ushr 22 and 0x7f}.${v ushr 12 and 0x3ff}.${v and 0xfff}"
    }
}
