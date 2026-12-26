// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.companion

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.io.OutputStream

internal object TvCompanionMdnsAndAssets {
    fun register(
        context: Context,
        serviceType: String,
        port: Int,
    ): Triple<NsdManager?, NsdManager.RegistrationListener?, NsdManager.RegistrationListener?> {
        var nsdManager: NsdManager? = null
        var regListener: NsdManager.RegistrationListener? = null
        var launcherListener: NsdManager.RegistrationListener? = null
        runCatching {
            val mgr = context.getSystemService(Context.NSD_SERVICE) as NsdManager
            nsdManager = mgr
            val info = NsdServiceInfo().apply {
                serviceName = "SmartTV-${Build.MODEL.take(18)}"
                this.serviceType = serviceType
                setPort(port)
            }
            val launcherInfo = NsdServiceInfo().apply {
                val isTv = context.packageManager.hasSystemFeature("android.software.leanback")
                serviceName = "SmartHomeLauncher-${Build.MODEL.take(18)}"
                this.serviceType = "_faserf-launcher._tcp."
                setPort(port)
                setAttribute("device_class", if (isTv) "android_tv" else "android_mobile")
            }
            val mainListener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            }
            regListener = mainListener
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, mainListener)
            val lListener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            }
            launcherListener = lListener
            runCatching { mgr.registerService(launcherInfo, NsdManager.PROTOCOL_DNS_SD, lListener) }
        }
        return Triple(nsdManager, regListener, launcherListener)
    }

    fun unregister(
        nsdManager: NsdManager?,
        regListener: NsdManager.RegistrationListener?,
        launcherListener: NsdManager.RegistrationListener?,
    ) {
        runCatching { regListener?.let { nsdManager?.unregisterService(it) } }
        runCatching { launcherListener?.let { nsdManager?.unregisterService(it) } }
    }

    fun serveAsset(
        context: Context,
        output: OutputStream,
        assetPath: String,
        contentType: String,
        writeJson: (OutputStream, Int, String) -> Unit,
    ) {
        val bytes = runCatching { context.assets.open(assetPath).use { it.readBytes() } }.getOrNull()
        if (bytes == null) {
            writeJson(output, 404, """{"ok":false,"error":"Asset missing"}""")
            return
        }
        val hdr = "HTTP/1.1 200 OK\r\nContent-Type: $contentType\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nContent-Security-Policy: default-src 'self'; style-src 'self' 'unsafe-inline'\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n"
        output.write(hdr.toByteArray(Charsets.US_ASCII))
        output.write(bytes)
        output.flush()
    }
}
