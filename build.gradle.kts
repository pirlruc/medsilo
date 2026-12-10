plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.androidx.room) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.kover) apply false
    alias(libs.plugins.dokka) apply false
    alias(libs.plugins.roborazzi) apply false
    alias(libs.plugins.cyclonedx)
}

tasks.named<Wrapper>("wrapper") {
    doLast {
        val status =
            ProcessBuilder("sh", "gradle/kover-visibility/install.sh")
                .directory(rootDir)
                .inheritIO()
                .start()
                .waitFor()
        if (status != 0) error("kover visibility install failed: $status")
    }
}

allprojects {
    tasks.named<org.cyclonedx.gradle.CyclonedxDirectTask>("cyclonedxDirectBom") {
        includeConfigs = listOf("runtimeClasspath", "debugRuntimeClasspath", "releaseRuntimeClasspath")
    }
}
