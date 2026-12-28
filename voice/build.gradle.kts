plugins {
    alias(libs.plugins.android.library)
    `maven-publish`
}

android {
    namespace = "com.elonext.poco.voice.android"
    compileSdk = libs.versions.compileSdk.get().toInt()
    buildToolsVersion = libs.versions.buildTools.get()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            // x86_64 só entra com -Ppoco.emulator=true. Vale para o pacote de teste; no aplicativo, quem filtra é ele.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            if (providers.gradleProperty("poco.emulator").orNull == "true") abiFilters += "x86_64"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests { isIncludeAndroidResources = true } }
    lint { abortOnError = true; warningsAsErrors = false; checkDependencies = true }
    publishing { singleVariant("release") { withSourcesJar() } }
}

kotlin {
    explicitApi()
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17); allWarningsAsErrors.set(true) }
}

dependencies {
    api(project(":voice-core"))
    api(project(":voice-onnx"))
    api(project(":engine"))
    implementation(libs.onnxruntime.android)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext)
    androidTestImplementation(project(":instant"))
    androidTestImplementation(project(":thermal"))
    androidTestImplementation(project(":memory"))
    androidTestImplementation(project(":battery"))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext)
}

afterEvaluate { publishing { publications { create<MavenPublication>("release") { from(components["release"]) } } } }
