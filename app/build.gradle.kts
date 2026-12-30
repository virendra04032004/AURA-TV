import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val auraPrivateDir = File(System.getProperty("user.home"), ".config/aura-discover")
val forcePublic = providers.gradleProperty("auraPublic").orNull == "true"
val configuredUrl = if (forcePublic) "" else auraPrivateDir.resolve("api-url").takeIf { it.isFile }?.readText()?.trim().orEmpty()
val configuredToken = if (forcePublic) "" else auraPrivateDir.resolve("access-token").takeIf { it.isFile }?.readText()?.trim().orEmpty()
val discoverEnabled = configuredUrl.isNotEmpty() || configuredToken.isNotEmpty()
if (discoverEnabled) {
    require(Regex("https://aura-discover-api[.][a-z0-9-]+[.]workers[.]dev").matches(configuredUrl)) {
        "Invalid private Discover API URL; use -PauraPublic=true for a launcher-only build."
    }
    require(Regex("[A-Za-z0-9_-]{43}").matches(configuredToken)) {
        "Invalid private Discover token; use -PauraPublic=true for a launcher-only build."
    }
}
// Public builds never contain the private endpoint or token, including when built on the owner's PC.
val auraApiUrl = if (discoverEnabled) configuredUrl else ""
val auraAccessToken = if (discoverEnabled) configuredToken else ""
val weatherCity = providers.gradleProperty("auraWeatherCity").orNull ?: if (discoverEnabled) "Pune" else ""
val weatherLat = providers.gradleProperty("auraWeatherLat").orNull ?: if (discoverEnabled) "18.52" else ""
val weatherLon = providers.gradleProperty("auraWeatherLon").orNull ?: if (discoverEnabled) "73.86" else ""
val weatherEnabled = weatherCity.isNotBlank() && (weatherLat.toDoubleOrNull()?.let { it in -90.0..90.0 } == true) &&
    (weatherLon.toDoubleOrNull()?.let { it in -180.0..180.0 } == true)
fun quoted(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ") + "\""

android {
    lint {
        // Standalone GitHub distribution, not Google Play.
        if (forcePublic) {
            disable += "ExpiredTargetSdkVersion"
        }
    }

    buildFeatures { buildConfig = true }
    namespace = "com.aura.tv"
    compileSdk = 30

    defaultConfig {
        applicationId = if (discoverEnabled) "com.aura.tv" else "com.aura.tv.launcher"
        minSdk = 26
        targetSdk = 30

        buildConfigField("String", "AURA_API_BASE_URL", "\"$auraApiUrl\"")
        buildConfigField("String", "AURA_ACCESS_TOKEN", "\"$auraAccessToken\"")
        buildConfigField("boolean", "AURA_DISCOVER_ENABLED", discoverEnabled.toString())
        buildConfigField("boolean", "AURA_WEATHER_ENABLED", weatherEnabled.toString())
        buildConfigField("String", "AURA_WEATHER_CITY", quoted(if (weatherEnabled) weatherCity else ""))
        buildConfigField("String", "AURA_WEATHER_LAT", quoted(if (weatherEnabled) weatherLat else ""))
        buildConfigField("String", "AURA_WEATHER_LON", quoted(if (weatherEnabled) weatherLon else ""))
        versionCode = 2
        versionName = if (discoverEnabled) "1.1-rc1" else "1.1.0"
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
