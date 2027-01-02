plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kover)
    alias(libs.plugins.play.publisher)
}

// Firebase's plugin is applied only when app/google-services.json is present:
// CI and fresh clones carry none, so without this guard the build would fail.
// Without it Tellypad builds cleanly with cloud sync dormant.
if (file("google-services.json").exists()) {
    apply(plugin = libs.plugins.google.services.get().pluginId)
} else {
    logger.lifecycle("tellypad: app/google-services.json not found; building with Firebase sync dormant.")
}

// versionCode is the commit count, so every build of main is newer than the
// last. A shallow clone undercounts: run scripts/unshallow.sh before a release.
fun git(vararg args: String): String? = try {
    val result = providers.exec {
        commandLine("git", *args)
        isIgnoreExitValue = true
    }
    result.standardOutput.asText.get().trim().takeIf { result.result.get().exitValue == 0 && it.isNotEmpty() }
} catch (e: Exception) {
    logger.warn("Version derivation: git ${args.joinToString(" ")} failed: ${e.message}")
    null
}

// Release signing comes from the environment, so no key is ever in the repo:
// RELEASE_KEYSTORE_FILE, RELEASE_KEYSTORE_PASSWORD, RELEASE_KEY_ALIAS and
// RELEASE_KEY_PASSWORD, all or none (docs/RELEASES.md). With none, release
// builds are unsigned and can't be installed.
fun releaseEnv(name: String): String? = providers.environmentVariable(name).orNull?.takeIf { it.isNotBlank() }

val releaseKeystorePath = releaseEnv("RELEASE_KEYSTORE_FILE")
val releaseKeystorePassword = releaseEnv("RELEASE_KEYSTORE_PASSWORD")
val releaseKeyAlias = releaseEnv("RELEASE_KEY_ALIAS")
val releaseKeyPassword = releaseEnv("RELEASE_KEY_PASSWORD")
val releaseVars = listOf(releaseKeystorePath, releaseKeystorePassword, releaseKeyAlias, releaseKeyPassword)
val releaseSigningConfigured = releaseVars.all { it != null }
check(releaseSigningConfigured || releaseVars.all { it == null }) {
    "Set all of RELEASE_KEYSTORE_FILE, RELEASE_KEYSTORE_PASSWORD, RELEASE_KEY_ALIAS and " +
        "RELEASE_KEY_PASSWORD, or none to build unsigned (docs/RELEASES.md)."
}

val commitCount: Int = git("rev-list", "--count", "HEAD")?.toIntOrNull() ?: 1
val shortSha: String = git("rev-parse", "--short", "HEAD") ?: "unknown"
val buildTimeMillis: Long = git("show", "-s", "--format=%ct", "HEAD")?.toLongOrNull()?.times(1000L) ?: 0L

android {
    namespace = "tv.tellypad"
    // The SDK the session-start hook installs (.claude/hooks/session-start.sh).
    // 37.1: Compose 1.13 (BOM 2026.12) requires the 37.1 minor API level.
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "tv.tellypad"
        // Android 12: what Chromecast with Google TV and the Google TV Streamer run or can update to.
        minSdk = 31
        targetSdk = 36
        versionCode = commitCount
        versionName = "$commitCount+$shortSha"
        buildConfigField("long", "BUILD_TIME_MILLIS", "${buildTimeMillis}L")
        // Optional: films and shows then work without each TV being given a key. Anyone can read it
        // out of the APK, so it's only for a key whose owner accepts that (docs/RELEASES.md).
        val tmdbKey = releaseEnv("TMDB_API_KEY").orEmpty()
        check(tmdbKey.all { it.isLetterOrDigit() || it in "._-" }) { "TMDB_API_KEY has unexpected characters." }
        buildConfigField("String", "TMDB_API_KEY", "\"$tmdbKey\"")
        // Where server/ runs, or empty for a build that gets the Bundesliga from ESPN (docs/RELEASES.md).
        val server = providers.gradleProperty("tellypad.server").getOrElse("").trim()
        check(server.isEmpty() || Regex("https://[a-z0-9.-]+").matches(server)) { "tellypad.server isn't an https:// address without a path." }
        buildConfigField("String", "SERVER", "\"$server\"")
        // Installed from GitHub rather than Google Play, so that's where its updates come from.
        buildConfigField("boolean", "FROM_GITHUB", "false")
    }

    signingConfigs {
        // One debug key for every machine and CI, committed on purpose: debug APKs are
        // what gets installed until Play, and each must install over the last.
        // It's Android's standard debug key (password "android"), not a secret.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("release") {
            if (releaseSigningConfigured) {
                storeFile = file(releaseKeystorePath!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        // Debug builds install beside the release (tv.tellypad.debug), named so the two are
        // easy to tell apart.
        debug {
            applicationIdSuffix = ".debug"
            manifestPlaceholders["appLabel"] = "Tellypad Debug"
            manifestPlaceholders["launcherIcon"] = "@mipmap/ic_launcher_debug"
            buildConfigField("boolean", "FROM_GITHUB", "true")
        }
        release {
            manifestPlaceholders["appLabel"] = "Tellypad"
            manifestPlaceholders["launcherIcon"] = "@mipmap/ic_launcher"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            if (releaseSigningConfigured) signingConfig = signingConfigs.getByName("release")
        }
        // The APK on GitHub: as fast as the release, since Android runs debuggable apps slowly, but
        // the same app, key and update path as debug, so each installs over the other.
        create("sideload") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            applicationIdSuffix = ".debug"
            manifestPlaceholders["appLabel"] = "Tellypad Debug"
            manifestPlaceholders["launcherIcon"] = "@mipmap/ic_launcher_debug"
            buildConfigField("boolean", "FROM_GITHUB", "true")
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    // Installing its own updates, which only the builds from GitHub may ask to do.
    sourceSets.getByName("sideload") {
        manifest.srcFile("src/debug/AndroidManifest.xml")
        res.directories.add("src/debug/res")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
    }
}

// Screenshot tests write PNGs only when asked: -Proborazzi.test.record=true.
tasks.withType<Test>().configureEach {
    // Robolectric's native graphics read FileDescriptor internals on JDK 17+.
    jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
    // Split Robolectric/Roborazzi classes across forks without starving the Gradle daemon's memory.
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
    if (project.hasProperty("roborazzi.test.record")) {
        jvmArgs("-Droborazzi.test.record=true")
        outputs.upToDateWhen { false }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

play {
    // Authenticate via ANDROID_PUBLISHER_CREDENTIALS (populated from secrets.PLAY_SERVICE_ACCOUNT_JSON
    // in .github/workflows/release.yml).
    track.set("internal")
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidlog.logging.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.googleid)
    implementation(libs.play.services.auth)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.zxing.core)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    testImplementation(libs.junit)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
