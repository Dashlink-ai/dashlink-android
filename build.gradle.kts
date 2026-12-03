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
        val libsDir = layout.projectDirectory.dir("libs").asFile
        libsDir.mkdirs()
        val version = project.findProperty("SDK_VERSION").toString()
        val groupPath = "com/github/Dashlink-ai/dashlink-android/$version"
        val mavenDir = layout.buildDirectory.dir("repo/$groupPath").get().asFile
        mavenDir.mkdirs()
        val aarName = "dashlink-android-$version.aar"
        aar.copyTo(mavenDir.resolve(aarName), overwrite = true)
        mavenDir.resolve("dashlink-android-$version.pom").writeText(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <project xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd"
                xmlns="http://maven.apache.org/POM/4.0.0"
                xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
              <modelVersion>4.0.0</modelVersion>
              <groupId>com.github.Dashlink-ai</groupId>
              <artifactId>dashlink-android</artifactId>
              <version>$version</version>
              <packaging>aar</packaging>
            </project>
            """.trimIndent(),
        )
        // JitPack expects Maven Local layout (~/.m2/repository/...).
        val m2Dir = File(System.getProperty("user.home"), ".m2/repository/$groupPath")
        m2Dir.mkdirs()
        aar.copyTo(File(m2Dir, aarName), overwrite = true)
        File(m2Dir, "dashlink-android-$version.pom").writeText(
            mavenDir.resolve("dashlink-android-$version.pom").readText(),
        )
        // JitPack also scans root libs/.
        libsDir.mkdirs()
        aar.copyTo(libsDir.resolve(aarName), overwrite = true)
    }
}
