plugins { alias(libs.plugins.android.test) }

android {
    namespace = "com.elonext.poco.macrobenchmark"
    compileSdk = libs.versions.compileSdk.get().toInt()
    buildToolsVersion = libs.versions.buildTools.get()
    defaultConfig {
        minSdk = 29
        targetSdk = libs.versions.targetSdk.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes { create("minified") { isDebuggable = true; signingConfig = signingConfigs.getByName("debug"); matchingFallbacks += "release" } }
    targetProjectPath = ":sample"
    experimentalProperties["android.experimental.self-instrumenting"] = true
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17); allWarningsAsErrors.set(true) } }
androidComponents { beforeVariants { it.enable = it.buildType == "minified" } }

dependencies {
    implementation(libs.benchmark.macro)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.ext)
    implementation(libs.uiautomator)
}
