plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.megajava505.androidport.runtimeipc"
    compileSdk = 36
    enableKotlin = false

    defaultConfig {
        minSdk = 29
    }

    buildFeatures {
        aidl = true
    }
}
