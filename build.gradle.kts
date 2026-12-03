plugins {
    id("com.android.library") version "8.3.2" apply false
    id("com.android.application") version "8.3.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
    id("com.vanniktech.maven.publish") version "0.29.0" apply false
}

// JitPack collects release AARs from root `libs/` after :library:assembleRelease.
tasks.register("jitpackInstall") {
    group = "build"
    description = "Assembles the library AAR and copies it for JitPack artifact discovery."
    dependsOn(":library:assembleRelease")
    doLast {
        val aarDir = layout.projectDirectory.dir("library/build/outputs/aar").asFile
        val aar = aarDir.listFiles()?.firstOrNull { it.name.endsWith("-release.aar") }
            ?: error("No release AAR under library/build/outputs/aar")
        val libsDir = layout.buildDirectory.dir("libs").get().asFile
        libsDir.mkdirs()
        aar.copyTo(libsDir.resolve("dashlink-android-${project.findProperty("SDK_VERSION")}.aar"), overwrite = true)
    }
}
