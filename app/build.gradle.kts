plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
val build = System.getenv("GITHUB_RUN_NUMBER")?.toInt() ?: 0
val keyFile = System.getenv("KEYSTORE_FILE")
android {
    namespace = "app.lowllm"
    compileSdk = 34
    defaultConfig {
        applicationId = "app.lowllm"
        minSdk = 26
        targetSdk = 34
        versionCode = 100 + build
        versionName = "1.1.$build"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    signingConfigs {
        if (keyFile != null) create("release") {
            storeFile = file(keyFile)
            storeType = "PKCS12"
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = "lowllm"
            keyPassword = System.getenv("KEYSTORE_PASSWORD")
        }
    }
    buildTypes { getByName("release") { signingConfig = signingConfigs.findByName("release") } }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
