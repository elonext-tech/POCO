package com.elonext.poco.instant.apps

import com.elonext.poco.instant.contracts.AppCatalog
import com.elonext.poco.instant.contracts.AppMatch
import com.elonext.poco.instant.contracts.AppNames
import com.elonext.poco.instant.contracts.AppResolution
import com.elonext.poco.instant.contracts.InstalledApp
import com.elonext.poco.instant.contracts.KnownApp
import com.elonext.poco.instant.contracts.MatchKind
import com.elonext.poco.instant.contracts.Similarity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppResolverTest {
    private val whatsapp = InstalledApp("com.whatsapp", "WhatsApp")
    private val business = InstalledApp("com.whatsapp.w4b", "WhatsApp Business")
    private val fire = InstalledApp("com.dts.freefireth", "Free Fire")
    private val fireMax = InstalledApp("com.dts.freefiremax", "Free Fire MAX")
    private val notes = InstalledApp("org.example.notes", "Anotações Rápidas")

    private val dictionary = listOf(
        KnownApp("whatsapp", "WhatsApp", listOf("zap"), listOf("com.whatsapp", "com.whatsapp.w4b")),
        KnownApp("freefire", "Free Fire", listOf("ff"), listOf("com.dts.freefireth")),
        KnownApp("freefiremax", "Free Fire MAX", listOf("ff"), listOf("com.dts.freefiremax")),
        KnownApp("telegram", "Telegram", emptyList(), listOf("org.telegram.messenger")),
    )
    private val names = AppNames { name ->
        dictionary.filter { it.name.lowercase() == name || name in it.aliases }.map { AppMatch(it, exact = true) }
            .ifEmpty { if (name == "telegran") listOf(AppMatch(dictionary[3], exact = false, similarity = 0.9f)) else emptyList() }
    }
    private val similarity = Similarity { a, b -> if (a == b) 1f else if (a.dropLast(1) == b.dropLast(1)) 0.95f else 0.5f }

    private class Catalog(var apps: List<InstalledApp>) : AppCatalog {
        var reads = 0
        var listener: (() -> Unit)? = null
        var duringRead: () -> Unit = {}
        override suspend fun installed(): List<InstalledApp> { reads++; return apps.also { duringRead() } }
        override fun observe(onChange: () -> Unit): AutoCloseable { listener = onChange; return AutoCloseable { listener = null } }
    }

    private fun resolver(vararg apps: InstalledApp) = AppResolver(Catalog(apps.toList()), names, similarity)

    @Test fun `apelido abre o primeiro pacote instalado`() = runTest {
        assertEquals(AppResolution.Found(whatsapp, MatchKind.ALIAS), resolver(business, whatsapp).resolve("zap", "zap"))
        assertEquals(AppResolution.Found(business, MatchKind.ALIAS), resolver(business).resolve("zap", "Zap"))
    }

    @Test fun `variante escrita vence a ordem do dicionario`() = runTest {
        assertEquals(AppResolution.Found(business, MatchKind.EXACT), resolver(whatsapp, business).resolve("whatsapp", "WhatsApp Business"))
    }

    @Test fun `dois verbetes instalados pedem escolha e um so abre`() = runTest {
        assertEquals(AppResolution.Several(listOf(fire, fireMax)), resolver(fireMax, fire).resolve("ff", "ff"))
        assertEquals(AppResolution.Found(fireMax, MatchKind.ALIAS), resolver(fireMax).resolve("ff", "ff"))
    }

    @Test fun `conhecido ausente nunca vira outro parecido`() = runTest {
        val fake = InstalledApp("org.fake", "Telegram")
        assertEquals(AppResolution.NotInstalled("Telegram"), resolver(fake, whatsapp).resolve("telegram", "Telegram"))
        assertEquals(AppResolution.NotInstalled("Telegram"), resolver(whatsapp).resolve("telegran", "telegran"))
        assertEquals(AppResolution.NotInstalled("Free Fire MAX"), resolver(fire).resolve("free fire max", "free fire max"))
    }

    @Test fun `rotulo igual ignora acento e caixa`() = runTest {
        assertEquals(AppResolution.Found(notes, MatchKind.EXACT), resolver(notes).resolve("anotacoes rapidas", "anotações rápidas"))
    }

    @Test fun `rotulo parecido e marcado como aproximado`() = runTest {
        assertEquals(AppResolution.Found(notes, MatchKind.FUZZY), resolver(notes).resolve("anotacoes rapidaz", "anotacoes rapidaz"))
        val twin = InstalledApp("org.example.twin", "Anotações Rápidat")
        assertEquals(AppResolution.Several(listOf(notes, twin)), resolver(notes, twin).resolve("anotacoes rapidaz", "anotacoes rapidaz"))
    }

    @Test fun `desconhecido e vazio`() = runTest {
        assertEquals(AppResolution.NotInstalled(null), resolver(notes).resolve("aplicativo inexistente", "aplicativo inexistente"))
        assertEquals(AppResolution.NotInstalled(null), resolver(notes).resolve(" ", "?!"))
    }

    @Test fun `desativado e informado e nao atrapalha a alternativa`() = runTest {
        val off = whatsapp.copy(enabled = false)
        assertEquals(AppResolution.Disabled(off), resolver(off).resolve("zap", "zap"))
        assertEquals(AppResolution.Found(business, MatchKind.ALIAS), resolver(off, business).resolve("zap", "zap"))
        assertEquals(AppResolution.Disabled(off), resolver(off, business).resolve("whatsapp", "WhatsApp"))
    }

    @Test fun `outra variante`() = runTest {
        assertEquals(AppResolution.Found(business, MatchKind.CONTEXT), resolver(whatsapp, business, notes).other(whatsapp))
        assertEquals(AppResolution.Found(whatsapp, MatchKind.CONTEXT), resolver(whatsapp, business).other(business))
        assertEquals(AppResolution.Found(fire, MatchKind.CONTEXT), resolver(fire, fireMax).other(fireMax))
        assertEquals(AppResolution.NotInstalled(null), resolver(whatsapp, notes).other(whatsapp))
    }

    @Test fun `lista fica em memoria ate o aviso`() = runTest {
        val catalog = Catalog(listOf(whatsapp))
        val resolver = AppResolver(catalog, names, similarity)
        assertNull("nada registrado antes do uso", catalog.listener)
        repeat(3) { resolver.resolve("zap", "zap") }
        assertEquals(1, catalog.reads)
        catalog.apps = emptyList()
        catalog.listener!!.invoke()
        assertEquals(AppResolution.NotInstalled("WhatsApp"), resolver.resolve("zap", "zap"))
        assertEquals(2, catalog.reads)
        resolver.close()
        assertNull(catalog.listener)
    }

    @Test fun `aviso durante a leitura nao se perde`() = runTest {
        val catalog = Catalog(emptyList())
        catalog.duringRead = { catalog.duringRead = {}; catalog.apps = listOf(whatsapp); catalog.listener!!.invoke() }
        assertEquals(AppResolution.Found(whatsapp, MatchKind.ALIAS), AppResolver(catalog, names, similarity).resolve("zap", "zap"))
        assertEquals(2, catalog.reads)
    }
}
