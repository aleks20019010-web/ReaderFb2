package com.nightread.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resume

data class DiscoveredWebDavServer(
    val url: String,
    val name: String,
    val requiresAuth: Boolean = false,
    val isHttps: Boolean = false,
    val source: String = "LAN",
    val isConfirmedDav: Boolean = true
)

/**
 * Автопоиск локальных WebDAV/KaraDAV серверов через mDNS (NsdManager)
 * и быстрое параллельное сканирование домашней подсети Wi-Fi/LAN.
 */
object KaraDavDiscoveryHelper {
    private const val TAG = "KaraDavDiscovery"

    private const val TCP_CONNECT_TIMEOUT_MS = 220
    private const val MAX_TCP_CONCURRENCY = 96
    private const val MAX_HTTP_PROBE_CONCURRENCY = 16
    private const val MDNS_SCAN_WINDOW_MS = 3_500L

    private val PRIMARY_PORTS = listOf(8080, 8081, 8085, 8000, 5005, 5006, 80, 443)
    private val EXTRA_PORTS_FOR_KNOWN_HOST = listOf(8080, 8081, 8085, 8000, 5000, 5005, 5006, 8443, 8888, 80, 443)
    private val HTTPS_PORTS = setOf(443, 8443, 5006)
    private val SUBPATHS_TO_TRY = listOf("", "/webdav", "/dav")
    private val MDNS_SERVICE_TYPES = listOf("_webdav._tcp.", "_webdavs._tcp.", "_http._tcp.")
    private val HTTP_MDNS_KEYWORDS = listOf("karadav", "webdav", "dav", "nextcloud", "owncloud", "books", "cloud", "nightread")
    private val DAV_SERVER_KEYWORDS = listOf("karadav", "webdav", "dav", "rclone", "nextcloud", "owncloud", "sabredav", "caddy", "synology", "qnap")
    private val NON_ROUTER_PORTS = setOf(8080, 8081, 8085, 8000, 5000, 5005, 5006, 8443, 8888)

    private const val MINIMAL_PROPFIND = """<?xml version="1.0" encoding="utf-8"?>
<D:propfind xmlns:D="DAV:">
  <D:prop>
    <D:resourcetype/>
  </D:prop>
</D:propfind>"""

    suspend fun discoverServers(
        context: Context,
        onServerFound: ((DiscoveredWebDavServer) -> Unit)? = null
    ): List<DiscoveredWebDavServer> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext ?: context
        val checker = SyncNetworkChecker(appCtx)
        val lanNet = checker.findLocalLanNetwork()
        val found = ConcurrentHashMap<String, DiscoveredWebDavServer>()
        val probeClient = buildProbeClient(lanNet)
        val httpSemaphore = Semaphore(MAX_HTTP_PROBE_CONCURRENCY)

        fun recordServer(server: DiscoveredWebDavServer) {
            val normalizedKey = KaraDavManager.normalizeServerUrl(server.url).lowercase()
            val cleanServer = server.copy(url = KaraDavManager.normalizeServerUrl(server.url))
            val existing = found.putIfAbsent(normalizedKey, cleanServer)
            if (existing == null) {
                Log.d(TAG, "Discovered WebDAV server: ${cleanServer.url} (${cleanServer.source}, auth=${cleanServer.requiresAuth})")
                onServerFound?.invoke(cleanServer)
            }
        }

        // 1. Probe previously saved server host first (all common ports)
        val savedHost = KaraDavManager.getConfig(appCtx).serverUrl.toHttpUrlOrNull()?.host
        val localIp = findLocalPrivateIpv4(appCtx, lanNet)
        val subnetPrefix = localIp?.substringBeforeLast('.', "")?.takeIf { it.count { c -> c == '.' } == 2 }
        Log.d(TAG, "Starting WebDAV discovery: localIp=$localIp subnet=$subnetPrefix lanNet=${lanNet != null} savedHost=$savedHost")

        try {
            coroutineScope {
                val mdnsJob = async {
                    runMdnsDiscovery(
                        context = appCtx,
                        probeClient = probeClient,
                        httpSemaphore = httpSemaphore,
                        onFound = ::recordServer
                    )
                }

                val savedJob = if (!savedHost.isNullOrBlank()) {
                    async {
                        probeHostAcrossPorts(
                            host = savedHost,
                            ports = EXTRA_PORTS_FOR_KNOWN_HOST,
                            lanNet = lanNet,
                            probeClient = probeClient,
                            httpSemaphore = httpSemaphore,
                            sourceLabel = "Сохранённый хост",
                            onFound = ::recordServer
                        )
                    }
                } else {
                    null
                }

                val subnetJob = if (!subnetPrefix.isNullOrBlank()) {
                    async {
                        scanSubnet(
                            subnetPrefix = subnetPrefix,
                            ownIp = localIp,
                            lanNet = lanNet,
                            probeClient = probeClient,
                            httpSemaphore = httpSemaphore,
                            onFound = ::recordServer
                        )
                    }
                } else {
                    null
                }

                savedJob?.await()
                subnetJob?.await()
                mdnsJob.await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Discovery ended with error: ${e.message}")
        } finally {
            runCatching { probeClient.connectionPool.evictAll() }
            runCatching { probeClient.dispatcher.executorService.shutdown() }
        }

        sortDiscoveredServers(found.values)
    }

    internal fun sortDiscoveredServers(servers: Collection<DiscoveredWebDavServer>): List<DiscoveredWebDavServer> {
        return servers.sortedWith(
            compareByDescending<DiscoveredWebDavServer> { it.name.contains("karadav", ignoreCase = true) || it.url.contains("karadav", ignoreCase = true) }
                .thenByDescending { it.isConfirmedDav }
                .thenByDescending { it.source == "mDNS" }
                .thenBy { it.requiresAuth }
                .thenBy { it.isHttps }
                .thenBy { it.url }
        )
    }

    internal fun extractMdnsBasePath(attributes: Map<String, ByteArray>?): String {
        if (attributes.isNullOrEmpty()) return ""
        val rawBytes = attributes.entries.firstOrNull { it.key.equals("path", ignoreCase = true) }?.value ?: return ""
        val raw = runCatching { rawBytes.toString(Charsets.UTF_8).trim() }.getOrDefault("")
        if (raw.isEmpty() || raw == "/") return ""
        val normalized = "/" + raw.trim('/')
        return normalized
    }

    internal fun buildCandidateSubpaths(mdnsPath: String? = null): List<String> {
        val result = LinkedHashSet<String>()
        val cleanMdns = mdnsPath?.trim().orEmpty().let { raw ->
            if (raw.isEmpty() || raw == "/") "" else "/" + raw.trim('/')
        }
        if (cleanMdns.isNotEmpty()) result.add(cleanMdns)
        result.addAll(SUBPATHS_TO_TRY)
        return result.toList()
    }

    private suspend fun scanSubnet(
        subnetPrefix: String,
        ownIp: String?,
        lanNet: Network?,
        probeClient: OkHttpClient,
        httpSemaphore: Semaphore,
        onFound: (DiscoveredWebDavServer) -> Unit
    ) = coroutineScope {
        val tcpSemaphore = Semaphore(MAX_TCP_CONCURRENCY)
        val candidateHosts = (1..254)
            .map { "$subnetPrefix.$it" }
            .filter { it != ownIp }

        val openTargets = candidateHosts.flatMap { host ->
            PRIMARY_PORTS.map { port -> host to port }
        }.map { (host, port) ->
            async {
                tcpSemaphore.withPermit {
                    currentCoroutineContext().ensureActive()
                    if (isTcpPortOpen(host, port, lanNet)) {
                        host to port
                    } else {
                        null
                    }
                }
            }
        }.awaitAll().filterNotNull()

        if (openTargets.isEmpty()) return@coroutineScope

        openTargets.map { (host, port) ->
            async {
                val scheme = if (port in HTTPS_PORTS) "https" else "http"
                httpSemaphore.withPermit {
                    currentCoroutineContext().ensureActive()
                    val server = verifyWebDavEndpoint(
                        probeClient = probeClient,
                        scheme = scheme,
                        host = host,
                        port = port,
                        displayNameHint = null,
                        sourceLabel = "LAN"
                    )
                    if (server != null) {
                        onFound(server)
                    }
                }
            }
        }.awaitAll()
    }

    private suspend fun probeHostAcrossPorts(
        host: String,
        ports: List<Int>,
        lanNet: Network?,
        probeClient: OkHttpClient,
        httpSemaphore: Semaphore,
        sourceLabel: String,
        onFound: (DiscoveredWebDavServer) -> Unit
    ) = coroutineScope {
        val tcpSemaphore = Semaphore(16)
        ports.map { port ->
            async {
                val open = tcpSemaphore.withPermit {
                    currentCoroutineContext().ensureActive()
                    isTcpPortOpen(host, port, lanNet)
                }
                if (!open) return@async
                val scheme = if (port in HTTPS_PORTS) "https" else "http"
                httpSemaphore.withPermit {
                    currentCoroutineContext().ensureActive()
                    val server = verifyWebDavEndpoint(
                        probeClient = probeClient,
                        scheme = scheme,
                        host = host,
                        port = port,
                        displayNameHint = null,
                        sourceLabel = sourceLabel
                    )
                    if (server != null) onFound(server)
                }
            }
        }.awaitAll()
    }

    private suspend fun runMdnsDiscovery(
        context: Context,
        probeClient: OkHttpClient,
        httpSemaphore: Semaphore,
        onFound: (DiscoveredWebDavServer) -> Unit
    ) {
        val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        val resolveMutex = Mutex()
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()
        val discoveredInfos = ConcurrentHashMap<String, NsdServiceInfo>()

        try {
            coroutineScope {
                withTimeoutOrNull(MDNS_SCAN_WINDOW_MS) {
                    MDNS_SERVICE_TYPES.forEach { serviceType ->
                        val listener = object : NsdManager.DiscoveryListener {
                            override fun onDiscoveryStarted(regType: String) {
                                Log.d(TAG, "mDNS started for $regType")
                            }

                            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                                val name = serviceInfo.serviceName.orEmpty()
                                val type = serviceInfo.serviceType.orEmpty()
                                val isExplicitDav = type.contains("webdav", ignoreCase = true)
                                val matchesHttpKeyword = HTTP_MDNS_KEYWORDS.any { name.contains(it, ignoreCase = true) }
                                if (!isExplicitDav && !matchesHttpKeyword) return
                                val key = "${type.lowercase()}|${name.lowercase()}"
                                discoveredInfos.putIfAbsent(key, serviceInfo)
                            }

                            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
                            override fun onDiscoveryStopped(serviceType: String) {}
                            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                                Log.w(TAG, "mDNS start failed for $serviceType: code=$errorCode")
                            }
                            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
                        }
                        listeners.add(listener)
                        runCatching {
                            nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
                        }
                    }

                    // Poll and resolve collected mDNS services sequentially (Android NsdManager limitation)
                    val resolvedKeys = HashSet<String>()
                    repeat(7) {
                        delay(450L)
                        currentCoroutineContext().ensureActive()
                        val pending = discoveredInfos.entries.filter { it.key !in resolvedKeys }
                        for ((key, info) in pending) {
                            resolvedKeys.add(key)
                            val resolved = resolveMutex.withLock {
                                resolveNsdService(nsdManager, info)
                            } ?: continue
                            val host = resolved.host?.hostAddress ?: continue
                            val port = resolved.port
                            if (port <= 0) continue
                            val scheme = if (resolved.serviceType.orEmpty().contains("webdavs", ignoreCase = true) || port in HTTPS_PORTS) {
                                "https"
                            } else {
                                "http"
                            }
                            val nameHint = resolved.serviceName?.takeIf { it.isNotBlank() }
                            val mdnsPath = extractMdnsBasePath(resolved.attributes)
                            httpSemaphore.withPermit {
                                currentCoroutineContext().ensureActive()
                                val verified = verifyWebDavEndpoint(
                                    probeClient = probeClient,
                                    scheme = scheme,
                                    host = host,
                                    port = port,
                                    displayNameHint = nameHint,
                                    sourceLabel = "mDNS",
                                    mdnsPath = mdnsPath
                                )
                                if (verified != null) {
                                    onFound(verified)
                                }
                            }
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "mDNS discovery error: ${e.message}")
        } finally {
            listeners.forEach { listener ->
                runCatching { nsdManager.stopServiceDiscovery(listener) }
            }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun resolveNsdService(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo
    ): NsdServiceInfo? = withTimeoutOrNull(1_500L) {
        suspendCancellableCoroutine { cont ->
            val listener = object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    if (cont.isActive) cont.resume(null)
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    if (cont.isActive) cont.resume(info)
                }
            }
            try {
                nsdManager.resolveService(serviceInfo, listener)
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    private fun isTcpPortOpen(host: String, port: Int, lanNet: Network?): Boolean {
        val socket = try {
            lanNet?.socketFactory?.createSocket() ?: Socket()
        } catch (_: Exception) {
            return false
        }
        return try {
            socket.connect(InetSocketAddress(host, port), TCP_CONNECT_TIMEOUT_MS)
            true
        } catch (_: Exception) {
            false
        } finally {
            runCatching { socket.close() }
        }
    }

    internal fun verifyWebDavEndpoint(
        probeClient: OkHttpClient,
        scheme: String,
        host: String,
        port: Int,
        displayNameHint: String?,
        sourceLabel: String,
        mdnsPath: String? = null
    ): DiscoveredWebDavServer? {
        val defaultPort = (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
        val baseOrigin = if (defaultPort) "$scheme://$host" else "$scheme://$host:$port"
        val isNonRouterPort = port in NON_ROUTER_PORTS
        var weakFallback: DiscoveredWebDavServer? = null

        for (subpath in buildCandidateSubpaths(mdnsPath)) {
            val candidateUrl = baseOrigin + subpath
            val probe = probeSingleUrl(probeClient, candidateUrl, isNonRouterPort, sourceLabel)
            if (probe != null) {
                val finalName = buildServerDisplayName(
                    hint = displayNameHint,
                    serverHeader = probe.serverHeader,
                    realm = probe.realm,
                    host = host,
                    port = port,
                    subpath = subpath
                )
                val server = DiscoveredWebDavServer(
                    url = candidateUrl,
                    name = finalName,
                    requiresAuth = probe.requiresAuth,
                    isHttps = scheme == "https",
                    source = sourceLabel,
                    isConfirmedDav = probe.isConfirmedDav
                )
                if (probe.isConfirmedDav) {
                    return server
                }
                if (weakFallback == null) {
                    weakFallback = server
                }
            }
        }
        return weakFallback
    }

    private data class ProbeMatch(
        val requiresAuth: Boolean,
        val serverHeader: String,
        val realm: String,
        val isConfirmedDav: Boolean = true
    )

    private fun probeSingleUrl(
        client: OkHttpClient,
        url: String,
        isNonRouterPort: Boolean,
        sourceLabel: String
    ): ProbeMatch? {
        var sawDavHeader = false
        var sawPropfindAllow = false
        var serverHeader = ""
        var realm = ""

        // 1. Fast OPTIONS check
        try {
            val optReq = Request.Builder()
                .url(url.trimEnd('/') + "/")
                .method("OPTIONS", null)
                .header("Connection", "close")
                .build()
            client.newCall(optReq).execute().use { resp ->
                serverHeader = resp.header("Server").orEmpty()
                val dav = resp.header("DAV").orEmpty()
                val allow = resp.header("Allow").orEmpty()
                val wwwAuth = resp.header("WWW-Authenticate").orEmpty()
                if (wwwAuth.isNotBlank()) realm = extractRealm(wwwAuth)
                sawDavHeader = dav.isNotBlank()
                sawPropfindAllow = allow.contains("PROPFIND", ignoreCase = true) || allow.contains("MKCOL", ignoreCase = true)

                if (sawDavHeader || sawPropfindAllow) {
                    return ProbeMatch(
                        requiresAuth = resp.code == 401,
                        serverHeader = serverHeader,
                        realm = realm
                    )
                }
                if (resp.code == 401 && looksLikeDav(serverHeader, realm)) {
                    return ProbeMatch(
                        requiresAuth = true,
                        serverHeader = serverHeader,
                        realm = realm
                    )
                }
            }
        } catch (_: Exception) {
            return null
        }

        // 2. Minimal PROPFIND Depth: 0 verification
        return try {
            val propReq = Request.Builder()
                .url(url.trimEnd('/') + "/")
                .method("PROPFIND", MINIMAL_PROPFIND.toRequestBody("application/xml; charset=utf-8".toMediaType()))
                .header("Depth", "0")
                .header("Connection", "close")
                .build()
            client.newCall(propReq).execute().use { resp ->
                val srv = resp.header("Server").orEmpty().ifBlank { serverHeader }
                val dav = resp.header("DAV").orEmpty()
                val allow = resp.header("Allow").orEmpty()
                val wwwAuth = resp.header("WWW-Authenticate").orEmpty()
                val foundRealm = if (wwwAuth.isNotBlank()) extractRealm(wwwAuth) else realm
                val hasDav = sawDavHeader || dav.isNotBlank()
                val hasAllow = sawPropfindAllow || allow.contains("PROPFIND", ignoreCase = true) || allow.contains("MKCOL", ignoreCase = true)
                val davHint = looksLikeDav(srv, foundRealm)

                when {
                    resp.code == 207 -> ProbeMatch(requiresAuth = false, serverHeader = srv, realm = foundRealm, isConfirmedDav = true)
                    hasDav || hasAllow -> ProbeMatch(requiresAuth = resp.code == 401, serverHeader = srv, realm = foundRealm, isConfirmedDav = true)
                    resp.code == 401 && davHint -> ProbeMatch(requiresAuth = true, serverHeader = srv, realm = foundRealm, isConfirmedDav = true)
                    resp.code == 401 && sourceLabel == "mDNS" && wwwAuth.isNotBlank() -> {
                        ProbeMatch(requiresAuth = true, serverHeader = srv, realm = foundRealm, isConfirmedDav = false)
                    }
                    else -> null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun looksLikeDav(serverHeader: String, realm: String): Boolean {
        val combined = "$serverHeader $realm".lowercase()
        return DAV_SERVER_KEYWORDS.any { combined.contains(it) }
    }

    private fun extractRealm(wwwAuth: String): String {
        val match = Regex("""realm\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE).find(wwwAuth)
        return match?.groupValues?.getOrNull(1).orEmpty()
    }

    private fun buildServerDisplayName(
        hint: String?,
        serverHeader: String,
        realm: String,
        host: String,
        port: Int,
        subpath: String
    ): String {
        val cleanHint = hint?.trim().orEmpty()
        val label = when {
            cleanHint.isNotBlank() -> cleanHint
            serverHeader.contains("karadav", ignoreCase = true) || realm.contains("karadav", ignoreCase = true) -> "KaraDAV"
            realm.isNotBlank() -> realm
            serverHeader.isNotBlank() -> serverHeader.substringBefore('/').trim()
            else -> "WebDAV"
        }
        val pathPart = subpath.ifBlank { "" }
        return "$label ($host:$port$pathPart)"
    }

    private fun findLocalPrivateIpv4(context: Context, lanNet: Network?): String? {
        if (lanNet != null) {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val fromLink = runCatching {
                cm?.getLinkProperties(lanNet)?.linkAddresses
                    ?.mapNotNull { it.address as? Inet4Address }
                    ?.firstOrNull { isPrivateIpv4(it) }
                    ?.hostAddress
            }.getOrNull()
            if (!fromLink.isNullOrBlank()) return fromLink
        }

        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching null
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                val name = iface.name.orEmpty().lowercase()
                if (!iface.isUp || iface.isLoopback ||
                    name.startsWith("tun") || name.startsWith("ppp") ||
                    name.startsWith("tap") || name.startsWith("wg") || name.startsWith("ipsec")
                ) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && isPrivateIpv4(addr)) {
                        return@runCatching addr.hostAddress
                    }
                }
            }
            null
        }.getOrNull()
    }

    private fun isPrivateIpv4(addr: Inet4Address): Boolean {
        val bytes = addr.address
        if (bytes.size != 4) return false
        val a = bytes[0].toInt() and 0xFF
        val b = bytes[1].toInt() and 0xFF
        return a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
    }

    private fun buildProbeClient(lanNet: Network?): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectTimeout(750, TimeUnit.MILLISECONDS)
            .readTimeout(1_100, TimeUnit.MILLISECONDS)
            .writeTimeout(750, TimeUnit.MILLISECONDS)
            .callTimeout(1_800, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)

        if (lanNet != null) {
            builder.socketFactory(lanNet.socketFactory)
        }

        // Allow self-signed TLS only during LAN server discovery probes (no credentials sent).
        try {
            val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            })
            val sslContext = SSLContext.getInstance("TLS").apply {
                init(null, trustAll, SecureRandom())
            }
            builder.sslSocketFactory(sslContext.socketFactory, trustAll[0] as X509TrustManager)
            builder.hostnameVerifier(HostnameVerifier { _, _ -> true })
        } catch (_: Exception) {
        }

        return builder.build()
    }
}
