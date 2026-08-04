plugins {
    // Load the shared Kotlin plugin once; keep the Android plugin in :app so
    // -PskipAndroid never resolves the Android toolchain.
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
