pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "android-port"
include(":core:detection")
include(":core:runtime-api")

if (!providers.gradleProperty("skipAndroid").isPresent) {
    include(":app")
}
