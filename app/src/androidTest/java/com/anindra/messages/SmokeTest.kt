package com.anindra.messages

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Minimal instrumented smoke test (Lane 11): proves the androidTest source
 * set, runner and test APK wiring work, without launching MainActivity
 * (which needs permissions/SIM state and belongs in a dedicated UI test).
 *
 * Deferred-verify note (offline resolution): junit-ext 1.1.5 (catalogued,
 * wired) was in the local Gradle cache at audit time, but the BOM-managed
 * ui-test-junit4 1.13.0 was not (only 1.12.1 was), so the Compose ui-test
 * dependency is catalogued in libs.versions.toml but deliberately NOT wired
 * in app/build.gradle.kts yet. Lead must verify online resolution of
 * androidTestImplementation for both, then wire ui-test-junit4 as commented
 * there. assembleDebug/testDebugUnitTest do not resolve the androidTest
 * configuration, so main builds are unaffected either way.
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {

    @Test
    fun targetContextIsTheAppUnderTest() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.anindra.messages", context.packageName)
    }

    @Test
    fun mainActivityClassLoads() {
        assertNotNull(MainActivity::class.java)
    }
}
