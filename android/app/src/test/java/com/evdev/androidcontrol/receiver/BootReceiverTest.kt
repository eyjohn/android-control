package com.evdev.androidcontrol.receiver

import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BootReceiverTest {

    @Test
    fun testShouldAutoStartOnBoot() {
        val result = BootReceiver.shouldAutoStart(
            action = Intent.ACTION_BOOT_COMPLETED,
            autoStartOnBoot = true,
            connectionsEnabled = true
        )
        assertTrue(result)
    }

    @Test
    fun testShouldAutoStartOnPackageReplaced() {
        val result = BootReceiver.shouldAutoStart(
            action = Intent.ACTION_MY_PACKAGE_REPLACED,
            autoStartOnBoot = true,
            connectionsEnabled = true
        )
        assertTrue(result)
    }

    @Test
    fun testShouldNotAutoStartWhenAutoStartDisabled() {
        val result = BootReceiver.shouldAutoStart(
            action = Intent.ACTION_BOOT_COMPLETED,
            autoStartOnBoot = false,
            connectionsEnabled = true
        )
        assertFalse(result)
    }

    @Test
    fun testShouldNotAutoStartWhenConnectionsDisabled() {
        val result = BootReceiver.shouldAutoStart(
            action = Intent.ACTION_BOOT_COMPLETED,
            autoStartOnBoot = true,
            connectionsEnabled = false
        )
        assertFalse(result)
    }

    @Test
    fun testShouldNotAutoStartOnUnrelatedAction() {
        val result = BootReceiver.shouldAutoStart(
            action = Intent.ACTION_AIRPLANE_MODE_CHANGED,
            autoStartOnBoot = true,
            connectionsEnabled = true
        )
        assertFalse(result)
    }
}
