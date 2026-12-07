package de.waschbeken.heliolink

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.DeadObjectException
import android.os.Handler
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.waschbeken.heliolink.ble.LinkState
import de.waschbeken.heliolink.ble.StrapConnection
import de.waschbeken.heliolink.ble.isBluetoothGone
import de.waschbeken.heliolink.core.DeviceInfo
import de.waschbeken.heliolink.core.StrapEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * After the phone's Bluetooth restarted, the old link neither works nor reports that it is gone.
 * The connection must then throw it away and connect afresh instead of waiting on it forever.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StrapConnectionTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val logs = ArrayList<String>()

    private val listener = object : StrapConnection.Listener {
        override fun onLinkState(state: LinkState, detail: String?) = Unit
        override fun onEvent(event: StrapEvent) {
            if (event is StrapEvent.Log) logs += event.message
        }
        override fun onDeviceInfo(info: DeviceInfo) = Unit
    }

    private fun link(c: StrapConnection): BluetoothGatt? =
        StrapConnection::class.java.getDeclaredField("gatt").apply { isAccessible = true }.get(c) as BluetoothGatt?

    @Test
    fun restartReplacesTheStaleLink() {
        shadowOf(context.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        val c = StrapConnection(context, "AA:BB:CC:DD:EE:FF", ByteArray(16), Handler(Looper.getMainLooper()), listener)
        c.connect()
        val stale = assertNotNull(link(c))
        assertEquals(LinkState.CONNECTING, c.state)

        // connect() alone keeps the old link – that is what got stuck
        c.connect()
        assertTrue(link(c) === stale)

        c.restart("Bluetooth ist wieder an – verbinde")
        val fresh = assertNotNull(link(c))
        assertNotSame(stale, fresh)
        assertEquals(LinkState.CONNECTING, c.state)
        assertTrue(logs.contains("Bluetooth ist wieder an – verbinde"))

        // a connection the user paused stays closed
        c.close()
        c.restart("Bluetooth ist wieder an – verbinde")
        assertNull(link(c))
        assertEquals(LinkState.DISCONNECTED, c.state)
    }

    @Test
    fun recognisesTheBluetoothServiceGone() {
        assertTrue(isBluetoothGone(RuntimeException(DeadObjectException())))
        assertTrue(isBluetoothGone(DeadObjectException()))
        assertFalse(isBluetoothGone(RuntimeException("etwas anderes")))
    }

    private fun <T> assertNotNull(value: T?): T {
        org.junit.Assert.assertNotNull(value)
        return value!!
    }
}
