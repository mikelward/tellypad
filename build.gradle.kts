plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.google.services) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kover)
    alias(libs.plugins.play.publisher) apply false
}

// One coverage report across :core and :app's unit tests: ./gradlew koverHtmlReport.
dependencies {
    kover(project(":core"))
    kover(project(":app"))
}

kover {
    reports {
        // Catch blocks for platform failures are most of what is left uncovered.
        verify {
            rule("Line coverage") {
                minBound(80)
            }
        }
        filters {
            excludes {
                // Generated code, not ours to cover.
                classes("tv.tellypad.R", "tv.tellypad.R$*", "tv.tellypad.BuildConfig", "*ComposableSingletons*")
            }
        }
    }
}
