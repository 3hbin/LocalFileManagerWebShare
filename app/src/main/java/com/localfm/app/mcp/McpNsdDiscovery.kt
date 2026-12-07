package com.localfm.app.mcp

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * DNS-SD discovery for service type _lfm-mcp._tcp.
 * PC server must publish the same type for this to find hosts.
 * Does NOT replace auth — still requires token policy on connect.
 */
object McpNsdDiscovery {
    const val SERVICE_TYPE = "_lfm-mcp._tcp."

    suspend fun discover(ctx: Context, timeoutMs: Long = 4000L): List<McpServerConfig> =
        suspendCancellableCoroutine { cont ->
            val nsd = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
            val found = linkedMapOf<String, McpServerConfig>()
            val listener = object : NsdManager.DiscoveryListener {
                override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                    if (cont.isActive) cont.resume(found.values.toList())
                }
                override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
                override fun onDiscoveryStarted(serviceType: String?) {}
                override fun onDiscoveryStopped(serviceType: String?) {
                    if (cont.isActive) cont.resume(found.values.toList())
                }
                override fun onServiceFound(serviceInfo: NsdServiceInfo?) {
                    if (serviceInfo == null) return
                    try {
                        nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {}
                            override fun onServiceResolved(resolved: NsdServiceInfo?) {
                                if (resolved == null) return
                                val host = resolved.host?.hostAddress ?: return
                                val port = resolved.port
                                val name = resolved.serviceName ?: host
                                val id = "nsd-$host-$port"
                                found[id] = McpServerConfig(
                                    id = id,
                                    name = name,
                                    baseUrl = "http://$host:$port",
                                    useToken = true,
                                    kind = "lan"
                                )
                            }
                        })
                    } catch (_: Exception) {}
                }
                override fun onServiceLost(serviceInfo: NsdServiceInfo?) {}
            }
            try {
                nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            } catch (e: Exception) {
                cont.resume(emptyList())
                return@suspendCancellableCoroutine
            }
            val t = java.util.Timer()
            t.schedule(object : java.util.TimerTask() {
                override fun run() {
                    try { nsd.stopServiceDiscovery(listener) } catch (_: Exception) {}
                    if (cont.isActive) cont.resume(found.values.toList())
                }
            }, timeoutMs)
            cont.invokeOnCancellation {
                try { nsd.stopServiceDiscovery(listener) } catch (_: Exception) {}
                t.cancel()
            }
        }
}
