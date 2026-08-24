plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.megajava505.androidport.runtimeipc"
    compileSdk = 36

    defaultConfig {
        minSdk = 29
    }

    buildFeatures {
        aidl = true
    }
}

dependencies {
    api(project(":core:detection"))
    api(project(":core:runtime-api"))
}
