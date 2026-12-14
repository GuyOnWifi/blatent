package com.blatant.latent.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates the baseline profile the app ships: cold startup plus a walk of
 * the three tabs and the feed, so the startup path and the hot surfaces are
 * AOT-compiled from the first launch.
 *
 * Run on a connected device: ./gradlew :baselineprofile:connectedBaselineProfileAndroidTest
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(
        packageName = "com.blatant.latent",
        includeInStartupProfile = true,
    ) {
        // Cold startup to the home feed.
        pressHome()
        startActivityAndWait()

        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

        // First launch can land on the onboarding flow; get past it if so.
        val skip = device.wait(Until.findObject(By.textContains("Skip")), 3_000)
        if (skip != null) {
            skip.click()
            device.wait(Until.findObject(By.desc("Home")), 5_000)
        }

        // Tour the tabs the way a person would: record, profile, home.
        device.wait(Until.findObject(By.desc("Record")), 5_000)?.click()
        device.wait(Until.hasObject(By.desc("Record")), 5_000)
        device.wait(Until.findObject(By.desc("Profile")), 5_000)?.click()
        device.wait(Until.hasObject(By.textContains("All time")), 5_000)
        device.wait(Until.findObject(By.desc("Home")), 5_000)?.click()

        // Scroll the feed so LazyColumn item composition is profiled.
        device.swipe(
            device.displayWidth / 2, device.displayHeight * 3 / 4,
            device.displayWidth / 2, device.displayHeight / 4,
            500,
        )
        device.waitForIdle()
    }
}