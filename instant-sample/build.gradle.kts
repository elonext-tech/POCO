plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.elonext.poco.instant.sample"
    compileSdk = libs.versions.compileSdk.get().toInt()
    buildToolsVersion = libs.versions.buildTools.get()
    ndkVersion = libs.versions.ndk.get()
    defaultConfig {
        applicationId = "com.elonext.poco.instant.diagnostic"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0-dev"
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            if (providers.gradleProperty("poco.emulator").orNull == "true") abiFilters += "x86_64"
        }
    }
    // `with` traz o Instant Response; `without`, só o POCO Engine. A diferença entre os dois pacotes é o tamanho do pilar.
    flavorDimensions += "content"
    productFlavors {
        create("with") { dimension = "content"; isDefault = true }
        create("without") { dimension = "content"; applicationIdSuffix = ".base" }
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
    lint { abortOnError = true }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17); allWarningsAsErrors.set(true) } }

dependencies {
    implementation(project(":engine"))
    "withImplementation"(project(":instant"))
}
