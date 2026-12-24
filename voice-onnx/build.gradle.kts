plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    `maven-publish`
}

kotlin {
    jvmToolchain(21)
    explicitApi()
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
    withSourcesJar()
}

dependencies {
    api(project(":voice-core"))
    // A API Java do ONNX Runtime é a mesma no computador e no Android; quem monta o aplicativo traz a biblioteca nativa.
    compileOnly(libs.onnxruntime.jvm)
    testImplementation(libs.onnxruntime.jvm)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}

// Modelos e gravações ficam fora do repositório. Sem as pastas, os testes com modelo real FALHAM em vez de serem pulados; a tarefa
// `test` roda só os que não dependem delas e `realModelTest` roda os demais.
val models = providers.gradleProperty("poco.voice.models")
val corpus = providers.gradleProperty("poco.voice.corpus")
tasks.withType<Test>().configureEach {
    maxHeapSize = "2g"
    // A biblioteca nativa do ONNX Runtime 1.32 tem envio de estatísticas; os testes nunca o usam.
    environment("ORT_DISABLE_TELEMETRY", "1")
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
tasks.test {
    inputs.files(rootProject.fileTree("reports/voice/benchmark") { include("*comandos-ajuste.json") })
    useJUnit { excludeCategories("com.elonext.poco.voice.onnx.RealModel") }
}
tasks.register<Test>("realModelTest") {
    description = "Testes com modelos e vozes reais: -Ppoco.voice.models=<pasta> -Ppoco.voice.corpus=<pasta>"
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnit { includeCategories("com.elonext.poco.voice.onnx.RealModel") }
    models.orNull?.let { systemProperty("poco.voice.models", it) }
    corpus.orNull?.let { systemProperty("poco.voice.corpus", it) }
    providers.gradleProperty("poco.voice.report").orNull?.let { systemProperty("poco.voice.report", rootProject.file(it).absolutePath) }
    listOf("list", "limit", "pace", "context").forEach { name -> providers.gradleProperty("poco.voice.$name").orNull?.let { systemProperty("poco.voice.$name", it) } }
    // Sem isto a glibc guarda para si o que foi liberado, e a medida de memória não diz o que o modelo soltou.
    environment("MALLOC_MMAP_THRESHOLD_", "131072")
    environment("MALLOC_TRIM_THRESHOLD_", "131072")
    outputs.upToDateWhen { false }
}

publishing { publications { create<MavenPublication>("maven") { from(components["java"]) } } }
