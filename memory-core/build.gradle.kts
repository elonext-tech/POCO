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
    // Contratos dos pilares 01 e 02, em Kotlin puro: nada aqui carrega o LiteRT nem toca no Android.
    api(project(":core"))
    api(project(":neural-core"))
    testImplementation(project(":instant-core"))
    testImplementation(project(":thermal-core"))
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}

tasks.test {
    systemProperty("poco.models.dir", rootProject.file("models").absolutePath)
    inputs.dir(rootProject.file("models"))
    providers.gradleProperty("poco.memory.report").orNull?.let { systemProperty("poco.memory.report", rootProject.file(it).absolutePath) }
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

publishing { publications { create<MavenPublication>("maven") { from(components["java"]) } } }
