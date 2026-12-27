pluginManagement {
    repositories {
        google()
        // Espelho oficial do Maven Central mantido pelo Google; evita o limite 429 em IPs compartilhados.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}
rootProject.name = "elonext-poco-core"
include(":core", ":engine", ":neural-core", ":neural", ":neural-sample", ":instant-core", ":instant", ":instant-sample", ":thermal-core", ":thermal", ":memory-core", ":memory", ":battery-core", ":battery", ":voice-core", ":voice-onnx", ":voice", ":sample", ":benchmark", ":macrobenchmark")

// Assistente: módulos de elonext-tech/ELONEXT-AI-ULTRA (assistant/ORIGEM.md) e o aplicativo que junta tudo.
include(":assistant:neural-contract", ":assistant:intelligence-core", ":assistant:voice-sherpa", ":assistant:onnx-bridge", ":assistant:security", ":assistant:sync-engine", ":assistant:android-sdk", ":app")
project(":assistant:neural-contract").projectDir = file("assistant/third_party/neural-core")
