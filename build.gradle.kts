// Plugins are declared here (not applied) so every module resolves the same versions.
// AGP 9 has built-in Kotlin: Android modules do NOT apply org.jetbrains.kotlin.android.
// Declaring the Kotlin plugins below also aligns the Kotlin Gradle plugin used by AGP
// to the catalog's Kotlin version.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}
