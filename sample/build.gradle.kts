import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val sdkVersion: String = (findProperty("SDK_VERSION") as String?) ?: "1.0.0"
val dashlinkHost = localProps.getProperty("dashlink.host", "demo.dshl.in")
val dashlinkApiKey = localProps.getProperty("dashlink.apiKey", "dlk_sdk_REPLACE_ME")

android {
    namespace = "ai.dashlink.sample"
    compileSdk = 34

    defaultConfig {
        applicationId = "ai.dashlink.sample"
        minSdk = 21
        targetSdk = 34
        versionCode = 1
        versionName = sdkVersion
        manifestPlaceholders["dashlinkHost"] = dashlinkHost
        buildConfigField("String", "DASHLINK_HOST", "\"$dashlinkHost\"")
        buildConfigField("String", "DASHLINK_API_KEY", "\"$dashlinkApiKey\"")
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        allWarningsAsErrors = true
    }
}

dependencies {
    implementation(project(":library"))
    implementation("androidx.appcompat:appcompat:1.7.0")
}
