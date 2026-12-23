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
    // Só o pilar 01. O Neural Engine entra pelo contrato Specialist, para o caminho rápido nunca carregar o LiteRT.
    api(project(":core"))
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}

tasks.test {
    // Conjunto de avaliação independente: escrito por quem não viu a implementação.
    val evaluation = rootProject.layout.projectDirectory.dir("tests/instant")
    inputs.dir(evaluation).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("poco.instant.evaluation", evaluation.asFile.absolutePath)
    providers.gradleProperty("poco.instant.report").orNull?.let { systemProperty("poco.instant.report", rootProject.file(it).absolutePath) }
}

publishing { publications { create<MavenPublication>("maven") { from(components["java"]) } } }
