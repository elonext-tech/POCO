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
    api(project(":core"))
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}

tasks.test {
    // Os modelos reais são a entrada dos testes.
    val models = rootProject.layout.projectDirectory.dir("models")
    inputs.dir(models).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("poco.models.dir", models.asFile.absolutePath)
    val report = rootProject.layout.projectDirectory.dir("reports/neural")
    systemProperty("poco.reports.dir", report.asFile.absolutePath)
    providers.gradleProperty("poco.neural.report").orNull?.let { systemProperty("poco.neural.report", it) }
}

publishing { publications { create<MavenPublication>("maven") { from(components["java"]) } } }
