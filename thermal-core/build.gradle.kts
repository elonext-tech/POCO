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
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}

tasks.test { providers.gradleProperty("poco.thermal.report").orNull?.let { systemProperty("poco.thermal.report", rootProject.file(it).absolutePath) } }

publishing { publications { create<MavenPublication>("maven") { from(components["java"]) } } }
