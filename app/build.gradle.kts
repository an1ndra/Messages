plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.anindra.messages"
    compileSdk = 37
    compileSdkMinor = 2

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    defaultConfig {
        applicationId = "com.anindra.messages"
        minSdk = 29
        targetSdk = 36
        versionCode = 44
        versionName = "1.0.41"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // RELEASE_KEYSTORE lets a throwaway key stand in for a side build without
    // swapping the real release.keystore out of the way.
    val releaseKeystore = file(System.getenv("RELEASE_KEYSTORE") ?: "${rootProject.projectDir}/release.keystore")

    signingConfigs {
        create("release") {
            val ksFile = releaseKeystore
            if (ksFile.exists()) {
                val storePass = System.getenv("KEYSTORE_PASSWORD")
                val keyPass = System.getenv("KEY_PASSWORD")
                if (storePass != null && keyPass != null) {
                    storeFile = ksFile
                    storePassword = storePass
                    keyAlias = "messages"
                    keyPassword = keyPass
                }
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val ksFile = releaseKeystore
            signingConfig = if (ksFile.exists() &&
                System.getenv("KEYSTORE_PASSWORD") != null &&
                System.getenv("KEY_PASSWORD") != null
            ) {
                signingConfigs.getByName("release")
            } else {
                null
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        // android.util.Log and friends throw in local unit tests, which makes
        // any code that only logs a problem untestable. Returning defaults keeps
        // the logging (which is how import problems get diagnosed on a device)
        // without needing a Robolectric runner for pure-logic tests.
        unitTests.isReturnDefaultValues = true
    }
}

// StoreScreenshotTest and FeatureGraphicTest assert on files under fastlane/,
// which Gradle does not otherwise know are test inputs: editing
// the artwork left the test task UP-TO-DATE and reported a stale pass.
tasks.withType<Test>().configureEach {
    inputs.dir(rootProject.file("fastlane/metadata/android"))
        .withPropertyName("fastlaneMetadata")
        .optional()
}

dependencies {
    implementation(project(":mms"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material3.window.size)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.libphone)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.glance.preview)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    // L11 deferred wiring: libs.androidx.compose.ui.test.junit4 is catalogued
    // (BOM-managed) but intentionally not wired yet. BOM 2026.11.01 maps it to
    // 1.13.0, which was not in the local Gradle cache at audit time (only
    // 1.12.1 was). Lead must verify online resolution, then add:
    //   androidTestImplementation(platform(libs.androidx.compose.bom))
    //   androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    // assembleDebug/testDebugUnitTest do not resolve androidTest configs.

    // Test-only: production still sends through the vendored stack. This is
    // what lets the interop test prove the two stacks read each other's PDUs
    // before the app is switched over to :mms.
    testImplementation(project(":mms"))
    // Real org.json on the unit-test classpath; the android.jar stubs throw.
    testImplementation(libs.org.json)
}

// Fail fast on an unsigned release build locally: signingConfig stays null
// when the keystore/passwords above are absent, and AGP would otherwise
// happily assemble an unsigned APK. Presence checks only - secret values are
// never read here. CI (GitHub Actions sets CI=true) is exempt because the
// release workflow already fails on missing secrets and verifies the APK
// certificate with apksigner after the build.
abstract class VerifyReleaseSigningTask : DefaultTask() {
    @get:org.gradle.api.tasks.Input
    abstract val signingConfigured: org.gradle.api.provider.Property<Boolean>

    @get:org.gradle.api.tasks.Input
    abstract val ciEnvironment: org.gradle.api.provider.Property<Boolean>

    @org.gradle.api.tasks.TaskAction
    fun verify() {
        if (!signingConfigured.get() && !ciEnvironment.get()) {
            throw org.gradle.api.GradleException(
                "Release signing is not configured (no keystore/passwords). " +
                    "Set RELEASE_KEYSTORE, KEYSTORE_PASSWORD and KEY_PASSWORD, " +
                    "or build assembleDebug instead of assembleRelease."
            )
        }
    }
}

val verifyReleaseSigning = tasks.register(
    "verifyReleaseSigning",
    VerifyReleaseSigningTask::class.java
) {
    signingConfigured.set(android.buildTypes.getByName("release").signingConfig != null)
    ciEnvironment.set(System.getenv("CI") != null)
}
tasks.matching { it.name == "assembleRelease" }.configureEach {
    dependsOn(verifyReleaseSigning)
}
