import com.vanniktech.maven.publish.SonatypeHost

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("com.vanniktech.maven.publish")
}

val sdkVersion: String = (findProperty("SDK_VERSION") as String?) ?: "1.0.0"

android {
    namespace = "ai.dashlink.sdk"
    compileSdk = 34

    defaultConfig {
        minSdk = 21
        consumerProguardFiles("consumer-rules.pro")
        buildConfigField("String", "SDK_VERSION", "\"$sdkVersion\"")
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

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
    }
}

dependencies {
    implementation("com.android.installreferrer:installreferrer:2.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.12.2")
}

mavenPublishing {
    publishToMavenCentral(SonatypeHost.CENTRAL_PORTAL)
    if (providers.gradleProperty("SIGNING_REQUIRED").orElse("false").get().toBoolean()) {
        signAllPublications()
    }

    pom {
        name.set(project.findProperty("POM_NAME") as String?)
        description.set(project.findProperty("POM_DESCRIPTION") as String?)
        inceptionYear.set(project.findProperty("POM_INCEPTION_YEAR") as String?)
        url.set(project.findProperty("POM_URL") as String?)
        licenses {
            license {
                name.set(project.findProperty("POM_LICENSE_NAME") as String?)
                url.set(project.findProperty("POM_LICENSE_URL") as String?)
                distribution.set(project.findProperty("POM_LICENSE_DIST") as String?)
            }
        }
        developers {
            developer {
                id.set(project.findProperty("POM_DEVELOPER_ID") as String?)
                name.set(project.findProperty("POM_DEVELOPER_NAME") as String?)
                url.set(project.findProperty("POM_DEVELOPER_URL") as String?)
            }
        }
        scm {
            url.set(project.findProperty("POM_SCM_URL") as String?)
            connection.set(project.findProperty("POM_SCM_CONNECTION") as String?)
            developerConnection.set(project.findProperty("POM_SCM_DEV_CONNECTION") as String?)
        }
    }
}
