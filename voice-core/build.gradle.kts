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
    // Contratos em Kotlin puro. O roteador usa o Instant Response real; dos pilares 04 a 06 vêm só limites e políticas.
    api(project(":core"))
    api(project(":instant-core"))
    api(project(":thermal-core"))
    api(project(":memory-core"))
    api(project(":battery-core"))
    testImplementation(project(":neural-core"))
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}

tasks.test { testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }

publishing { publications { create<MavenPublication>("maven") { from(components["java"]) } } }
