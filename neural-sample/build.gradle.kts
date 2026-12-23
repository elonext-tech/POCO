plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.elonext.poco.neural.sample"
    compileSdk = libs.versions.compileSdk.get().toInt()
    buildToolsVersion = libs.versions.buildTools.get()
    ndkVersion = libs.versions.ndk.get()
    defaultConfig {
        applicationId = "com.elonext.poco.neural.diagnostic"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0-dev"
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            if (providers.gradleProperty("poco.emulator").orNull == "true") abiFilters += "x86_64"
        }
    }
    buildTypes {
        // R8 ativo para validar as regras do AAR. Assinado com a chave de debug: somente testes, nunca distribuição.
        create("minified") {
            initWith(getByName("release"))
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Só os modelos e o catálogo; sem GPU, o pacote mede o custo básico do engine.
    sourceSets["main"].assets.directories.add(rootProject.layout.projectDirectory.dir("models").asFile.path)
    androidResources { noCompress += listOf("tflite", "ref"); ignoreAssetsPattern = "!*.md:!.*" }
    flavorDimensions += "accelerator"
    productFlavors {
        create("cpu") { dimension = "accelerator"; isDefault = true }
        create("gpu") { dimension = "accelerator"; applicationIdSuffix = ".gpu" }
    }
    lint { abortOnError = true }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17); allWarningsAsErrors.set(true) } }

dependencies {
    implementation(project(":neural"))
    "gpuImplementation"(libs.litert.gpu)
}
