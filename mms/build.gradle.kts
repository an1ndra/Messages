plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.anindra.messages.mms"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        minSdk = 29
        consumerProguardFiles("consumer-rules.pro")
    }

    lint {
        // L11 integrator patch-note: abortOnError stays false until the lead
        // runs lint once and generates a baseline, because flipping it on
        // blind would fail :mms release builds on pre-existing findings.
        // Integrator steps: (1) ./gradlew :mms:lintDebug, (2) commit the
        // generated lint-baseline.xml here, (3) set abortOnError = true and
        // baseline = file("lint-baseline.xml"). checkReleaseBuilds = true
        // meanwhile gives release-lint coverage without failing on findings
        // (abortOnError = false), so the findings are at least visible.
        abortOnError = false
        checkReleaseBuilds = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The PDU and SMIL layers are deliberately free of android.* imports so they
    // run under plain JUnit; android.util.Log would otherwise throw in unit
    // tests and force a Robolectric runner on code that needs none.
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}
