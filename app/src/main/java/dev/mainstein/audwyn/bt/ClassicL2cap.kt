package dev.mainstein.audwyn.bt

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.Build
import android.os.ParcelUuid
import android.util.Property
import java.io.IOException
import java.lang.reflect.Constructor
import java.util.UUID

/**
 * The classic Bluetooth channel AirPods are controlled over. Android has sockets for it, but hands apps only the ones for
 * RFCOMM and Bluetooth LE. The way to this one is private, differs between versions and may close with any of them:
 * whoever asks has to live with a no.
 */
internal object ClassicL2cap {
    private const val TYPE_L2CAP = 3

    /** Replaced in tests, which have no Bluetooth. */
    @Volatile var open: (BluetoothDevice, Int, UUID) -> BluetoothSocket = ::create

    /**
     * Whether this phone is known to complete such a connection. The Bluetooth of older Android versions gives up on it
     * halfway, over a detail AirPods leave out. That was corrected for everyone with Android 17, and before in Google's
     * March 2026 update and in OxygenOS, ColorOS and realme UI for Android 16.
     */
    fun works(sdk: Int = Build.VERSION.SDK_INT, maker: String = Build.MANUFACTURER, patch: String = Build.VERSION.SECURITY_PATCH): Boolean = when {
        sdk >= 37 -> true
        sdk < 36 -> false
        maker.equals("google", ignoreCase = true) -> patch >= "2026-03"
        else -> maker.lowercase() in setOf("oneplus", "oppo", "realme")
    }

    /** A socket for channel [psm] of [device], not connected yet. Throws when this Android has none to offer. */
    internal fun create(device: BluetoothDevice, psm: Int, service: UUID): BluetoothSocket {
        val way = constructors().mapNotNull { c -> arguments(c.parameterTypes, device, psm, service)?.let { c to it } }.minByOrNull { it.second.size }
            ?: throw IOException("no L2CAP sockets on this Android")
        return try {
            way.first.apply { isAccessible = true }.newInstance(*way.second) as BluetoothSocket
        } catch (e: ReflectiveOperationException) {
            throw IOException("L2CAP socket refused", e.cause ?: e)
        } catch (e: RuntimeException) {
            throw IOException("L2CAP socket refused", e)
        }
    }

    /** Asked through one of Android's own classes: an app that asks itself is only shown the public ones. */
    private fun constructors(): List<Constructor<*>> = runCatching {
        @Suppress("UNCHECKED_CAST")
        val all = Property.of(Class::class.java, emptyArray<Constructor<*>>().javaClass, "declaredConstructors") as Property<Class<*>, Array<Constructor<*>>>
        all.get(BluetoothSocket::class.java).toList()
    }.getOrElse { BluetoothSocket::class.java.declaredConstructors.toList() }

    /**
     * The values for a constructor that takes [types], or null for one that isn't for connecting to a device. Over the
     * years the order changed and values joined in, but never their meaning: the first number is the type and the one just
     * before the service the channel, with a file between them once, still to be opened. The first two yes or no are
     * authentication and encryption. What follows the service are rarer wishes, all of them left at none.
     */
    internal fun arguments(types: Array<Class<*>>, device: BluetoothDevice, psm: Int, service: UUID): Array<Any?>? {
        val int = Int::class.javaPrimitiveType; val bool = Boolean::class.javaPrimitiveType
        val uuid = types.indexOfFirst { it == ParcelUuid::class.java }
        val type = types.indexOfFirst { it == int }
        val channel = uuid - 1
        if (BluetoothDevice::class.java !in types || channel <= type || types[channel] != int || types.take(uuid).count { it == bool } != 2) return null
        return Array(types.size) { n ->
            when (types[n]) {
                BluetoothDevice::class.java -> device
                BluetoothAdapter::class.java -> @Suppress("DEPRECATION") BluetoothAdapter.getDefaultAdapter()
                ParcelUuid::class.java -> ParcelUuid(service)
                int -> when { n == type -> TYPE_L2CAP; n == channel -> psm; n < channel -> -1; else -> 0 }
                bool -> n < channel
                Long::class.javaPrimitiveType -> 0L
                String::class.java -> ""
                else -> return null
            }
        }
    }
}
