plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    implementation(project(":core:detection"))
    implementation(project(":core:storage"))
    implementation(libs.commons.compress)
    implementation(libs.xz)

    testImplementation(kotlin("test-junit"))
    testImplementation(libs.junit)
}

tasks.test {
    useJUnit()
}
