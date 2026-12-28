// Melodix desktop (Windows first): a Compose Desktop window over the shared JVM parts
// (:api-spotify + :host-cdp). This module is new and standalone: no Android module
// depends on it, and it changes nothing in :app, so the Android build is unaffected.
//
//   ./gradlew :desktop:run                                   # run from source
//   ./gradlew :desktop:packageDistributionForCurrentOS       # Windows installer (.exe/.msi)
//   ./gradlew :desktop:createDistributable                   # portable app folder
//
// The Web Player page runs in a Chrome window the app starts itself (see ChromeLauncher);
// the signed-in session lives in a Melodix-owned Chrome profile under %LOCALAPPDATA%\Melodix.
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
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.ui)
    implementation(compose.foundation)
    implementation(libs.coroutines.swing)
    implementation(libs.okhttp)
}

compose.desktop {
    application {
        mainClass = "com.melodix.desktop.MainKt"
        nativeDistributions {
            // From :desktop:suggestRuntimeModules; the installed app runs on a cut-down Java.
            modules("java.instrument", "jdk.unsupported")
            targetFormats(
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Deb,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Dmg,
            )
            packageName = "Melodix"
            packageVersion = "1.0.0"
            description = "Melodix music player (GPL-3.0, based on Myspoti)"
            vendor = "Melodix"
            windows {
                iconFile.set(project.file("melodix.ico"))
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
