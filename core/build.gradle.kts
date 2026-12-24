plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kover)
    `java-library`
}

// Plain Kotlin on purpose: ranking, search and service choice are tested on the JVM with no
// Android SDK.
java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
}

dependencies {
    api(libs.androidlog.logging.core)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}
