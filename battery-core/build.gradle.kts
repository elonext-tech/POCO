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
    // Contratos em Kotlin puro. Do pilar 04 vem só o tipo dos parâmetros de inferência, para os dois ajustes se encadearem.
    api(project(":core"))
    api(project(":thermal-core"))
    testImplementation(project(":neural-core"))
    testImplementation(project(":memory-core"))
    testImplementation(project(":instant-core"))
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}

tasks.test {
    systemProperty("poco.models.dir", rootProject.file("models").absolutePath)
    inputs.dir(rootProject.file("models"))
    providers.gradleProperty("poco.battery.report").orNull?.let { systemProperty("poco.battery.report", rootProject.file(it).absolutePath) }
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

publishing { publications { create<MavenPublication>("maven") { from(components["java"]) } } }
