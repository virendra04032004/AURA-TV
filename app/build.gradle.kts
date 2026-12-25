import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val auraPrivateDir = File(System.getProperty("user.home"), ".config/aura-discover")
val auraApiUrl = auraPrivateDir.resolve("api-url").takeIf { it.isFile }?.readText()?.trim().orEmpty()
val auraAccessToken = auraPrivateDir.resolve("access-token").takeIf { it.isFile }?.readText()?.trim().orEmpty()
require(Regex("https://aura-discover-api[.][a-z0-9-]+[.]workers[.]dev").matches(auraApiUrl)) {
    "Run AURA production publish before building the APK."
}
require(Regex("[A-Za-z0-9_-]{43}").matches(auraAccessToken)) {
    "AURA private access token is missing or invalid."
}

android {
    buildFeatures { buildConfig = true }
    namespace = "com.aura.tv"
    compileSdk = 30

    defaultConfig {
        applicationId = "com.aura.tv"
        minSdk = 26
        targetSdk = 30

        buildConfigField("String", "AURA_API_BASE_URL", "\"$auraApiUrl\"")
        buildConfigField("String", "AURA_ACCESS_TOKEN", "\"$auraAccessToken\"")
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}
