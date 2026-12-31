package com.scrcpy.remote.companion

import android.annotation.SuppressLint
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * The phone's hotspot, turned on and off from the [RelayMain] process: Android gives that right to a
 * debugging session, and to no app. That process has no context to ask for the system's own
 * manager, so this speaks to the service behind it, by the names that it has had since Android 12.
 */
internal class Hotspot {
    /** Only what was turned on here is turned off here: the user may have wanted it for something else. */
    private var isOurs = false

    /** True once the phone has it on, or is about to. */
    @Synchronized
    fun turnOn(): Boolean {
        val answer = call("startTethering")
        // Without an answer, it may still come on later.
        if (answer == null || answer == NO_ERROR) isOurs = true
        return answer == NO_ERROR
    }

    @Synchronized
    fun turnOff(): Boolean {
        if (!isOurs) return true
        isOurs = false
        return call("stopTethering") == NO_ERROR
    }

    /** Null when the service did not say how it went. */
    @SuppressLint("PrivateApi")
    private fun call(name: String): Int? = try {
        val service = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null, "tethering") as IBinder
        val connector = Class.forName("android.net.ITetheringConnector")
        val method = connector.methods.first { it.name == name }
        val result = CompletableFuture<Int>()
        val target = Class.forName("android.net.ITetheringConnector\$Stub").getMethod("asInterface", IBinder::class.java)
            .invoke(null, service)
        method.invoke(target, *arguments(method, result))
        result.get(TIMEOUT_S, TimeUnit.SECONDS)
    } catch (e: Exception) {
        // Whatever is missing here, on this phone or in this version of Android, the watch has Bluetooth.
        System.err.println("$name: $e")
        null
    }

    private fun arguments(method: Method, result: CompletableFuture<Int>): Array<Any?> {
        // Who asks, then a more precise name for it, which is not needed.
        val names = ArrayDeque(listOf(SHELL, null))
        return method.parameterTypes.map { type ->
            when {
                type == String::class.java -> names.removeFirstOrNull()
                type == Int::class.java -> WIFI
                type.simpleName.endsWith("Parcel") -> request()
                else -> listener(type, result)
            }
        }.toTypedArray()
    }

    @SuppressLint("PrivateApi")
    private fun request(): Any? {
        val builder = Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder")
        val request = builder.getMethod("build").invoke(builder.getConstructor(Int::class.java).newInstance(WIFI))
        return checkNotNull(request).javaClass.getDeclaredMethod("getParcel").apply { isAccessible = true }.invoke(request)
    }

    /** What the service calls back is known by its binder alone, and has a single method. */
    private fun listener(type: Class<*>, result: CompletableFuture<Int>): Any {
        val binder = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != IBinder.FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
                data.enforceInterface(type.name)
                result.complete(data.readInt())
                return true
            }
        }
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, called, _ ->
            if (called.name == "asBinder") binder else null
        }
    }

    private companion object {
        const val SHELL = "com.android.shell"
        const val WIFI = 0
        const val NO_ERROR = 0
        const val TIMEOUT_S = 8L
    }
}
