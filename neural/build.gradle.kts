plugins {
    alias(libs.plugins.android.library)
    `maven-publish`
}

android {
    namespace = "com.elonext.poco.neural.android"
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
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Os modelos reais só entram no APK de teste; o AAR não carrega nenhum.
    sourceSets["androidTest"].assets.directories.add(rootProject.layout.projectDirectory.dir("models").asFile.path)
    testOptions { unitTests { isIncludeAndroidResources = true } }
    lint { abortOnError = true; warningsAsErrors = false; checkDependencies = true }
    publishing { singleVariant("release") { withSourcesJar() } }
}

kotlin {
    explicitApi()
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17); allWarningsAsErrors.set(true) }
}

dependencies {
    api(project(":neural-core"))
    api(project(":engine"))
    // Única cópia do runtime e do XNNPACK. Os aceleradores (litert-gpu, litert-npu-runtime-*) são
    // declarados pelo aplicativo que os quiser; sem eles o backend informa a ausência e a CPU atende.
    implementation(libs.litert)
    // O litert-api 2.5.0 pede a 33.5.0, com GHSA-xxph-c9ww-hj94. A restrição segue no POM para quem consome o módulo.
    constraints { implementation(libs.guava) }
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext)
    androidTestImplementation(libs.litert.gpu)
}

afterEvaluate { publishing { publications { create<MavenPublication>("release") { from(components["release"]) } } } }
