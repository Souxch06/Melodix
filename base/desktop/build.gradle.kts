// Melodix desktop (Windows first): a Compose Desktop window over the shared JVM parts
// (:api-spotify + :host-cdp). This module is new and standalone: no Android module
// depends on it, and it changes nothing in :app, so the Android build is unaffected.
//
//   ./gradlew :desktop:run                                   # run from source
//   ./gradlew :desktop:packageDistributionForCurrentOS       # Windows installer (.exe/.msi)
//   ./gradlew :desktop:createDistributable                   # portable app folder
//
// The Web Player page runs in a Chrome window the app starts itself (see ChromeLauncher);
// the signed-in session lives in a Melodix-owned Chrome profile under %LOCALAPPDATA%\MelodixData.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin {
    jvmToolchain(17)
}

// No `application` plugin here: Compose Desktop's application{} DSL below owns the
// `run` task and packaging, and a second run task would collide with it.
dependencies {
    implementation(project(":api"))
    implementation(project(":api-spotify"))
    implementation(project(":host-cdp"))
    implementation(project(":api-ytmusic"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.ui)
    implementation(compose.foundation)
    implementation(libs.coroutines.swing)
    implementation(libs.okhttp)
    // Windows' own window calls, to keep the player's window off the taskbar (Apache-2.0).
    implementation("net.java.dev.jna:jna-platform:5.17.0")
    // Decodes the Canvas clips. The jars hold native code, one per system.
    val os = System.getProperty("os.name")
    val fx = if (os.startsWith("Windows")) "win" else if (os.startsWith("Mac")) "mac" else "linux"
    for (part in listOf("base", "graphics", "media")) implementation("org.openjfx:javafx-$part:21.0.5:$fx")

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test {
    useJUnitPlatform()
    jvmArgs("-XX:TieredStopAtLevel=1")
    maxHeapSize = "2g"
    // The reason of a failure in the build log, not only its class.
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL; showStandardStreams = System.getenv("CI") != null }
    // The tests keep their settings out of the real folder.
    environment("LOCALAPPDATA", layout.buildDirectory.dir("test-home").get().asFile.path)
}

compose.desktop {
    application {
        mainClass = "com.melodix.desktop.MainKt"
        // The quick compiler only: screens open and scroll smoothly from the first time, which matters
        // more here than the speed of long computations (measured: playlists a third faster to draw).
        jvmArgs += "-XX:TieredStopAtLevel=1"
        // Melodix runs beside games: a small heap with the collector that costs least, given back to Windows when unused.
        jvmArgs += listOf("-Xms16m", "-Xmx320m", "-XX:+UseSerialGC", "-XX:MinHeapFreeRatio=10", "-XX:MaxHeapFreeRatio=25", "-XX:ReservedCodeCacheSize=64m")
        nativeDistributions {
            // From :desktop:suggestRuntimeModules; the installed app runs on a cut-down Java.
            modules("java.instrument", "java.management", "jdk.unsupported", "jdk.httpserver")
            targetFormats(
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Deb,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Dmg,
            )
            packageName = "Melodix"
            // Each GitHub build has a higher number: Windows then installs it over the previous one.
            packageVersion = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
            description = "Melodix music player (GPL-3.0, based on Myspoti)"
            vendor = "Melodix"
            windows {
                iconFile.set(project.file("melodix.ico"))
                // Never change it: it is how Windows knows a new installer is the same application.
                upgradeUuid = "c54fd89d-5fe4-5dd2-8804-6336d408b5e6"
                menu = true
                dirChooser = true
                perUserInstall = true
                shortcut = true
            }
            linux {
                packageName = "melodix"
                shortcut = true
            }
            macOS {
                bundleID = "com.melodix.app.desktop"
            }
        }
    }
}
