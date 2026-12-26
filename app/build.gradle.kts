plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val appId = (project.findProperty("APP_ID") as String?) ?: "app.lowllm.claude"
val versionMajor = (project.findProperty("VERSION_MAJOR") as String?)?.toInt() ?: 2
val versionMinor = (project.findProperty("VERSION_MINOR") as String?)?.toInt() ?: 0
val versionCodeBase = (project.findProperty("VERSION_CODE_BASE") as String?)?.toInt() ?: 20000

val ciRunNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
val buildNumber = ciRunNumber ?: ((System.currentTimeMillis() / 60_000L) - 29_000_000L).toInt().coerceAtLeast(1)
val keyFile = System.getenv("KEYSTORE_FILE")

android {
    namespace = "app.lowllm"
    compileSdk = 34

    defaultConfig {
        applicationId = appId
        minSdk = 26
        targetSdk = 34
        versionCode = versionCodeBase + buildNumber
        versionName = "$versionMajor.$versionMinor.$buildNumber"
        ndk { abiFilters += listOf("arm64-v8a") }
        externalNativeBuild { cmake { arguments += "-DCMAKE_BUILD_TYPE=Release" } }
    }

    signingConfigs {
        if (keyFile != null) create("release") {
            storeFile = file(keyFile)
            storeType = "PKCS12"
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = "lowllm"
            keyPassword = System.getenv("KEYSTORE_PASSWORD")
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = false
        }
    }

    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}
