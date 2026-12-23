plugins {
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.androidx.benchmark) apply false
}

allprojects {
    group = "com.elonext.poco"
    version = "0.1.0"
    // Dependências travadas: qualquer mudança de versão transitiva precisa ser explícita.
    dependencyLocking { lockAllConfigurations() }
    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
}
