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
include(":core:adapter")
include(":core:runtime-api")
include(":core:storage")
include(":core:input")
include(":core:trust")
include(":core:saves")
include(":core:archives")

if (!providers.gradleProperty("skipAndroid").isPresent) {
    include(":runtime-ipc")
    include(":runtime-mkxp")
    include(":runtime-wine")
    include(":app")
}
