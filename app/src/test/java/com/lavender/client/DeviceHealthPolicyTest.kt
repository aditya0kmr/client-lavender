package com.lavender.client

import com.lavender.client.device.DeviceHealthPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceHealthPolicyTest {
    @Test
    fun throttlesOnHighThermalOrLowUnpluggedBattery() {
        val normal = DeviceHealthPolicy.evaluate(batteryPct = 65, isCharging = false, temperatureC = 32.0f)
        assertFalse(normal.shouldThrottle3d)
        assertNull(normal.reason)

        val hot = DeviceHealthPolicy.evaluate(batteryPct = 80, isCharging = true, temperatureC = 41.5f)
        assertTrue(hot.shouldThrottle3d)
        assertNotNull(hot.reason)

        val lowBat = DeviceHealthPolicy.evaluate(batteryPct = 12, isCharging = false, temperatureC = 30.0f)
        assertTrue(lowBat.shouldThrottle3d)

        val lowCharging = DeviceHealthPolicy.evaluate(batteryPct = 12, isCharging = true, temperatureC = 30.0f)
        assertFalse(lowCharging.shouldThrottle3d)
    }
}
