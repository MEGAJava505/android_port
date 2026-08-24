plugins {
    alias(libs.plugins.android.library)
}

val sdlAndroidJava = rootProject.file(
    "third_party/src/SDL2/android-project/app/src/main/java",
)
val mkxpPreloadScripts = rootProject.file("third_party/src/mkxp-z/scripts/preload")
check(sdlAndroidJava.resolve("org/libsdl/app/SDLActivity.java").isFile) {
    "Pinned SDL2 Android Java lifecycle sources are missing; run tools/acquire_mkxp_sources.py"
}
check(mkxpPreloadScripts.resolve("win32_wrap.rb").isFile && mkxpPreloadScripts.resolve("kgl2_wrap.rb").isFile) {
    "Pinned mkxp-z compatibility scripts are missing; run tools/acquire_mkxp_sources.py"
}

android {
    namespace = "io.github.megajava505.androidport.runtimemkxp"
    compileSdk = 36

    defaultConfig {
        minSdk = 29
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "RUNTIME_VERSION", "\"0.2.0-dev\"")
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += "-DMKXP_RUNTIME_VERSION=0.2.0-dev"
                cppFlags += listOf("-std=c++20")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    onVariants(selector().all()) { variant ->
        variant.sources.java?.addStaticSourceDirectory(sdlAndroidJava.absolutePath)
        variant.sources.assets?.addStaticSourceDirectory(mkxpPreloadScripts.absolutePath)
    }
}

dependencies {
    implementation(project(":core:detection"))
    implementation(project(":core:runtime-api"))
    implementation(project(":runtime-ipc"))
    testImplementation(libs.junit)
}
