import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.library)
}

fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count > 0) digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

val stagedBox64 = rootProject.file("third_party/staged/box64/android/arm64-v8a/box64")
val stagedManifest = rootProject.file("third_party/staged/box64/android/arm64-v8a/build-manifest.json")
check(stagedBox64.isFile && stagedManifest.isFile) {
    "Verified Box64 Android staging is missing; run tools/build_box64_android.py and tools/verify_box64_android.py"
}
val box64Sha256 = sha256(stagedBox64)
val stagedManifestText = stagedManifest.readText(Charsets.UTF_8)
check(
    stagedManifestText.contains("\"revision\": \"e99ca51299ec897e6a96da6d00983d90406a836f\"") &&
        stagedManifestText.contains("\"artifactSha256\": \"$box64Sha256\"") &&
        stagedManifestText.contains("\"ndkRevision\": \"28.2.13676358\"") &&
        stagedManifestText.contains("\"stripped\": true"),
) {
    "Box64 staged provenance does not match the compiled runtime baseline"
}

val stagedVortekHost = rootProject.file(
    "third_party/staged/wine-profile/vortek-host/arm64-v8a/lib/libwine_vortek_host.so",
)
val stagedVortekHostManifest = rootProject.file(
    "third_party/staged/wine-profile/vortek-host/arm64-v8a/build-manifest.json",
)
check(stagedVortekHost.isFile && stagedVortekHostManifest.isFile) {
    "Verified Vortek host staging is missing; run tools/build_vortek_host_android.py and its verifier"
}
val vortekHostSha256 = sha256(stagedVortekHost)
val vortekHostManifestText = stagedVortekHostManifest.readText(Charsets.UTF_8)
check(
    vortekHostManifestText.contains(
        "\"sourceRevision\": \"86b60043afee150b9bd3567d24abe349d8a723c4\"",
    ) &&
        vortekHostManifestText.contains("\"artifactSha256\": \"$vortekHostSha256\"") &&
        vortekHostManifestText.contains("\"ndkRevision\": \"28.2.13676358\"") &&
        vortekHostManifestText.contains("\"contextEntryPointsExposed\": true") &&
        vortekHostManifestText.contains("\"diagnosticServerOnly\": true") &&
        vortekHostManifestText.contains("\"systemVulkanOnly\": true") &&
        vortekHostManifestText.contains("\"stripped\": true"),
) {
    "Vortek host staged provenance does not match the diagnostic system-Vulkan baseline"
}

val stagedVortekGuest = rootProject.file(
    "third_party/staged/wine-profile/vortek-guest/x86_64/lib/libvulkan_vortek.so",
)
val stagedVortekContextFixture = rootProject.file(
    "third_party/staged/wine-profile/vortek-guest/x86_64/bin/vortek_context_fixture",
)
val stagedVortekGuestManifest = rootProject.file(
    "third_party/staged/wine-profile/vortek-guest/x86_64/build-manifest.json",
)
check(
    stagedVortekGuest.isFile &&
        stagedVortekContextFixture.isFile &&
        stagedVortekGuestManifest.isFile,
) {
    "Verified Vortek guest/fixture staging is missing; run its builder and verifier"
}
val vortekGuestSha256 = sha256(stagedVortekGuest)
val vortekContextFixtureSha256 = sha256(stagedVortekContextFixture)
val vortekGuestManifestText = stagedVortekGuestManifest.readText(Charsets.UTF_8)
check(
    vortekGuestManifestText.contains(
        "\"sourceRevision\": \"ab7329c4b445a4abd9b9af91b8148e1ca41464fa\"",
    ) &&
        vortekGuestManifestText.contains("\"artifactSha256\": \"$vortekGuestSha256\"") &&
        vortekGuestManifestText.contains(
            "\"contextFixtureSha256\": \"$vortekContextFixtureSha256\"",
        ) &&
        vortekGuestManifestText.contains("\"diagnosticFixtureOnly\": true") &&
        vortekGuestManifestText.contains("\"ndkRevision\": \"28.2.13676358\"") &&
        vortekGuestManifestText.contains("\"stripped\": true"),
) {
    "Vortek guest/fixture staging does not match the diagnostic profile"
}

val generatedJniRoot = layout.buildDirectory.dir("generated/wineNativeJniLibs")
val prepareWineNativeJniLibs = tasks.register<Sync>("prepareWineNativeJniLibs") {
    from(stagedBox64) { rename { "libbox64.so" } }
    from(stagedVortekHost)
    into(generatedJniRoot.map { it.dir("arm64-v8a") })
}
val generatedDiagnosticAssetsRoot = layout.buildDirectory.dir("generated/wineDiagnosticAssets")
val prepareWineDiagnosticAssets = tasks.register<Sync>("prepareWineDiagnosticAssets") {
    from(stagedVortekGuest) {
        into("vortek")
        rename { "libvulkan_vortek.so" }
    }
    from(stagedVortekContextFixture) {
        into("vortek")
        rename { "vortek_context_fixture" }
    }
    into(generatedDiagnosticAssetsRoot)
}

android {
    namespace = "io.github.megajava505.androidport.runtimewine"
    compileSdk = 36

    defaultConfig {
        minSdk = 29
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
        buildConfigField("String", "RUNTIME_VERSION", "\"0.1.0-dev\"")
        buildConfigField("String", "BOX64_SHA256", "\"$box64Sha256\"")
        buildConfigField("String", "VORTEK_HOST_SHA256", "\"$vortekHostSha256\"")
        buildConfigField("String", "VORTEK_GUEST_SHA256", "\"$vortekGuestSha256\"")
        buildConfigField(
            "String",
            "VORTEK_CONTEXT_FIXTURE_SHA256",
            "\"$vortekContextFixtureSha256\"",
        )
        ndk {
            abiFilters += "arm64-v8a"
        }
        externalNativeBuild {
            cmake {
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

    packaging {
        jniLibs.keepDebugSymbols += "**/libbox64.so"
    }
}

androidComponents {
    onVariants(selector().all()) { variant ->
        variant.sources.jniLibs?.addStaticSourceDirectory(generatedJniRoot.get().asFile.absolutePath)
        variant.sources.assets?.addStaticSourceDirectory(
            generatedDiagnosticAssetsRoot.get().asFile.absolutePath,
        )
    }
}

tasks.named("preBuild").configure {
    dependsOn(prepareWineNativeJniLibs)
    dependsOn(prepareWineDiagnosticAssets)
}

dependencies {
    implementation(project(":core:detection"))
    implementation(project(":core:runtime-api"))
    implementation(project(":runtime-ipc"))
    testImplementation(libs.junit)
}
