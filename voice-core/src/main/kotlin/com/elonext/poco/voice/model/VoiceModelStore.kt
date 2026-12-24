package com.elonext.poco.voice.model

import com.elonext.poco.voice.contracts.ModelGap
import com.elonext.poco.voice.contracts.VoiceModel
import com.elonext.poco.voice.contracts.VoiceModelFile
import java.io.IOException
import java.io.InputStream
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

public sealed interface ModelState {
    /** Pasta pronta para carregar. Os nomes dos arquivos são os do catálogo. */
    public data class Ready(val folder: Path) : ModelState
    public data class Missing(val gap: ModelGap, val detail: String = "") : ModelState
}

/** O aparelho visto pelos modelos. */
public data class ModelDevice(val totalRamMb: Int, val abis: Set<String>)

/**
 * Modelos de voz no disco. Não acessa a internet: o aplicativo entrega os bytes de cada arquivo, e aqui eles são conferidos durante a cópia.
 * Um modelo só aparece quando está inteiro; o que sobrar de uma instalação interrompida é apagado por [clean].
 */
public class VoiceModelStore(private val root: Path, private val device: ModelDevice) {
    private val lock = Any()

    /** Conferência rápida: presença e tamanho. [verify] lê tudo e confere o SHA-256. */
    public fun state(model: VoiceModel): ModelState = synchronized(lock) {
        unfit(model)?.let { return it }
        val folder = folder(model)
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) return ModelState.Missing(ModelGap.NOT_INSTALLED)
        val broken = model.files.firstOrNull { f -> size(folder.resolve(f.name)) != f.bytes }
        if (broken != null) ModelState.Missing(ModelGap.CORRUPTED, broken.name) else ModelState.Ready(folder)
    }

    /** Relê o modelo inteiro. Use depois de falha ao carregar ou de tempos em tempos; leva segundos nos grandes. */
    public fun verify(model: VoiceModel): ModelState = synchronized(lock) {
        val state = state(model)
        if (state !is ModelState.Ready) return state
        for (f in model.files) {
            val digest = try {
                Files.newInputStream(state.folder.resolve(f.name)).use { digest(it, f.bytes, null) }
            } catch (_: IOException) { null }
            if (digest != f.sha256.lowercase()) return ModelState.Missing(ModelGap.CORRUPTED, f.name)
        }
        state
    }

    /**
     * Instala ou troca o modelo. [open] entrega os bytes de cada arquivo e é fechado aqui. Bytes errados, a mais ou a menos descartam a
     * instalação inteira e mantêm a que já existia. Falha de leitura ou de disco vira [ModelGap.NOT_INSTALLED] com o motivo.
     */
    public fun install(model: VoiceModel, open: (VoiceModelFile) -> InputStream): ModelState = synchronized(lock) {
        unfit(model)?.let { return it }
        val target = folder(model)
        val names = model.files.map { safe(it.name) }
        require(names.isNotEmpty() && names.toSet().size == names.size) { "Modelo com arquivos repetidos ou sem arquivos" }
        val work = root.resolve(WORK + target.fileName)
        try {
            Files.createDirectories(root)
            erase(work)
            Files.createDirectory(work)
            val free = Files.getFileStore(root).usableSpace
            if (free < model.bytes) return ModelState.Missing(ModelGap.NOT_INSTALLED, "Espaço livre insuficiente")
            for (f in model.files) {
                val file = work.resolve(safe(f.name))
                val digest = open(f).use { input -> FileChannel.open(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { digest(input, f.bytes, it) } }
                if (digest != f.sha256.lowercase()) return ModelState.Missing(ModelGap.CORRUPTED, f.name)
            }
            publish(work, target)
            return state(model)
        } catch (e: IOException) {
            return ModelState.Missing(ModelGap.NOT_INSTALLED, e.javaClass.simpleName)
        } finally {
            quietly { erase(work) }
        }
    }

    /** Verdadeiro quando não sobrou nada do modelo no disco. */
    public fun remove(model: VoiceModel): Boolean = synchronized(lock) {
        val folder = folder(model)
        quietly { erase(folder) }
        Files.notExists(folder, LinkOption.NOFOLLOW_LINKS)
    }

    /** Apaga instalações interrompidas e versões que não estão em [keep]. Devolve quantas pastas saíram. */
    public fun clean(keep: Collection<VoiceModel>): Int = synchronized(lock) {
        if (!Files.isDirectory(root)) return 0
        val wanted = keep.map { folder(it).fileName.toString() }.toSet()
        // Uma troca interrompida entre os dois passos deixa o modelo anterior ao lado: ele volta.
        for (name in children().filter { it.startsWith(OLD) }) {
            val original = root.resolve(name.removePrefix(OLD))
            if (Files.notExists(original)) quietly { Files.move(root.resolve(name), original) }
        }
        var gone = 0
        for (name in children()) if (name !in wanted) { quietly { erase(root.resolve(name)) }; if (Files.notExists(root.resolve(name))) gone++ }
        gone
    }

    private fun children() = Files.newDirectoryStream(root).use { s -> s.map { it.fileName.toString() } }

    private fun unfit(model: VoiceModel): ModelState.Missing? = when {
        model.abis.none { it in device.abis } -> ModelState.Missing(ModelGap.UNSUPPORTED_ABI, device.abis.sorted().joinToString())
        device.totalRamMb < model.minDeviceRamMb -> ModelState.Missing(ModelGap.NOT_ENOUGH_RAM, "${device.totalRamMb} de ${model.minDeviceRamMb} MB")
        else -> null
    }

    private fun publish(work: Path, target: Path) {
        val old = root.resolve(OLD + target.fileName)
        erase(old)
        val replaced = Files.exists(target, LinkOption.NOFOLLOW_LINKS)
        if (replaced) move(target, old)
        try {
            move(work, target)
        } catch (e: IOException) {
            if (replaced) move(old, target)
            throw e
        }
        quietly { erase(old) }
    }

    private fun move(from: Path, to: Path) {
        try { Files.move(from, to, StandardCopyOption.ATOMIC_MOVE) } catch (_: AtomicMoveNotSupportedException) { Files.move(from, to) }
    }

    private fun folder(model: VoiceModel): Path = root.resolve("${safe(model.id)}@${safe(model.version)}")

    /** Só nome simples: nada de pasta, caminho absoluto, `..` nem nome reservado desta classe. */
    private fun safe(name: String): String {
        require(NAME.matches(name) && !name.contains("..")) { "Nome inválido no modelo" }
        return name
    }

    private fun size(file: Path): Long = if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) Files.size(file) else -1

    /** SHA-256 dos [expected] bytes; null quando vêm a mais ou a menos. Para de ler assim que passa do tamanho. */
    private fun digest(input: InputStream, expected: Long, copy: FileChannel?): String? {
        val sha = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 16)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > expected) return null
            sha.update(buffer, 0, n)
            if (copy != null) { val b = java.nio.ByteBuffer.wrap(buffer, 0, n); while (b.hasRemaining()) copy.write(b) }
        }
        copy?.force(true)
        return if (total == expected) sha.digest().joinToString("") { "%02x".format(it) } else null
    }

    private fun erase(path: Path) {
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) Files.newDirectoryStream(path).use { s -> s.forEach { erase(it) } }
        Files.delete(path)
    }

    private inline fun quietly(block: () -> Unit) { try { block() } catch (_: IOException) { } }

    private companion object {
        const val WORK = ".novo-"
        const val OLD = ".antigo-"
        val NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")
    }
}
