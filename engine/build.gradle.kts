plugins {
    alias(libs.plugins.android.library)
    `maven-publish`
}

android {
    namespace = "com.elonext.poco.engine"
    compileSdk = libs.versions.compileSdk.get().toInt()
    buildToolsVersion = libs.versions.buildTools.get()
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            // x86_64 só entra com -Ppoco.emulator=true; nunca no artefato de distribuição.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            if (providers.gradleProperty("poco.emulator").orNull == "true") abiFilters += "x86_64"
        }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = libs.versions.cmake.get() } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // O catálogo é gerado por tools/catalog e empacotado como asset, sem cópia manual.
    sourceSets["main"].assets.directories.add(layout.buildDirectory.dir("generated/pocoCatalog").get().asFile.path)
    testOptions { unitTests { isIncludeAndroidResources = true } }
    lint { abortOnError = true; warningsAsErrors = false; checkDependencies = true }
    publishing { singleVariant("release") { withSourcesJar() } }
}

kotlin {
    explicitApi()
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17); allWarningsAsErrors.set(true) }
}

val packCatalog = tasks.register<Copy>("packCatalog") {
    from(rootProject.layout.projectDirectory.dir("catalog/poco")) { include("poco-catalog.json", "poco-catalog.sha256") }
    into(layout.buildDirectory.dir("generated/pocoCatalog/poco"))
}
tasks.named("preBuild") { dependsOn(packCatalog) }

dependencies {
    api(project(":core"))
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext)
    testImplementation(libs.coroutines.test)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext)
}

afterEvaluate { publishing { publications { create<MavenPublication>("release") { from(components["release"]) } } } }
