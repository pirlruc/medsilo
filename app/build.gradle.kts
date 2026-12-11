plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.room)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
    alias(libs.plugins.kover)
    alias(libs.plugins.roborazzi)
}

room {
    schemaDirectory("$projectDir/schemas")
}

// CUI-TEST-001: goldens are committed; gradle.properties turns verify on, so testDebugUnitTest compares them.
roborazzi {
    outputDir.set(layout.projectDirectory.dir("src/test/screenshots"))
}

android {
    namespace = "com.pirlruc.medsilo"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.pirlruc.medsilo"
        minSdk = 26
        targetSdk = 37
        versionCode = 5
        versionName = "0.5.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // ML Kit ships one native OCR library per ABI; x86 is dropped to bound APK size.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    val releaseStore = System.getenv("MEDSILO_KEYSTORE_FILE")
    signingConfigs {
        create("release") {
            if (!releaseStore.isNullOrBlank()) {
                storeFile = file(releaseStore)
                storePassword = System.getenv("MEDSILO_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("MEDSILO_KEY_ALIAS")
                keyPassword = System.getenv("MEDSILO_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Fail closed: a release APK is signed only when the keystore env is set.
            signingConfig = if (releaseStore.isNullOrBlank()) null else signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        warningsAsErrors = true
        // Version-available checks fail on every upstream release. Dependabot owns bumps.
        disable += listOf(
            "GradleDependency",
            "NewerVersionAvailable",
            "AndroidGradlePluginVersion",
        )
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }

    sourceSets.named("debug") {
        assets.directories.add(layout.projectDirectory.dir("schemas").asFile.path)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    implementation(project(":domain"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.google.material)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.sqlite)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.androidx.health.connect)
    constraints {
        // CVE-2026-102554 (GHSA-xxph-c9ww-hj94): connect-client pulls guava 32.0.0-jre through
        // kotlinx-coroutines-guava; the fix landed in 33.7.2-android.
        implementation(libs.guava) { because("CVE-2026-102554 fixed in 33.7.2-android") }
    }
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
    testImplementation(libs.kotest.property)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core.ktx)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

val statementCoverage = readKotlinThreshold("statement_coverage")
val branchCoverage = readKotlinThreshold("branch_coverage")

kover {
    reports {
        filters {
            excludes {
                // KT-TEST-002: generated Room and Compose singleton wrappers.
                classes(
                    "*_Impl",
                    "*_Impl\$*",
                    "*ComposableSingletons*",
                    "*.BuildConfig",
                    "*.R",
                    "*.R\$*",
                )
            }
        }
        verify {
            rule("statement coverage") {
                bound {
                    coverageUnits = kotlinx.kover.gradle.plugin.dsl.CoverageUnit.LINE
                    minValue = statementCoverage
                }
            }
            rule("branch coverage") {
                bound {
                    coverageUnits = kotlinx.kover.gradle.plugin.dsl.CoverageUnit.BRANCH
                    minValue = branchCoverage
                }
            }
        }
    }
}

fun readKotlinThreshold(key: String): Int {
    val file = rootProject.file("config/kotlin.profile.thresholds.yml")
    require(file.isFile) { "Missing ${file.path}" }
    val line = file.readLines().first { it.trimStart().startsWith("$key:") }
    val org = line.substringAfter(":").substringBefore("#").trim().toInt()
    return appDeviation(key) ?: org
}

/** :app only. :domain keeps the org floor. See docs/guardrail-deviations.yml. */
fun appDeviation(key: String): Int? {
    val file = rootProject.file("docs/guardrail-deviations.yml")
    if (!file.isFile) return null
    var matched = false
    for (raw in file.readLines()) {
        val trimmed = raw.trim()
        if (trimmed.startsWith("- id:")) {
            if (matched) return null
            matched = false
        }
        if (trimmed == "key: $key") matched = true
        if (matched && trimmed.startsWith("repo_value:")) {
            return trimmed.substringAfter(":").substringBefore("#").trim().toInt()
        }
    }
    return null
}

ktlint {
    android.set(true)
    filter {
        exclude("**/generated/**")
        exclude("**/build/**")
    }
}

detekt {
    buildUponDefaultConfig.set(true)
    allRules.set(false)
    // Preserve 1.x maxIssues: 0 (fail on Warning+, not only Error).
    failOnSeverity.set(dev.detekt.gradle.extensions.FailOnSeverity.Warning)
    config.setFrom(rootProject.files("config/detekt/detekt.yml"))
    source.setFrom("src/main/java")
    reportsDir.set(
        extensions.getByType<org.gradle.api.reporting.ReportingExtension>().baseDirectory.dir("detekt"),
    )
}

tasks.withType<dev.detekt.gradle.Detekt>().configureEach {
    jvmTarget.set("17")
}

// SC-LIC-001: checker-qual (MIT, annotations only, via guava) is not needed at runtime; the R8 release read works without it.
configurations.configureEach { exclude(group = "org.checkerframework", module = "checker-qual") }
