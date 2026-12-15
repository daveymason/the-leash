package ie.cyberdog.theleash.wear

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import ie.cyberdog.theleash.contract.AuditAction
import ie.cyberdog.theleash.contract.AuditSeverity
import ie.cyberdog.theleash.contract.WearCommandReceipt
import java.io.IOException
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object DeviceCensusCollector {
    internal const val MAX_HOSTS_LARGE_SUBNET = 128
    private const val THREAD_COUNT = 24
    private const val HOST_TIMEOUT_MS = 160
    private const val AWAIT_SECONDS = 18L
    private val probePorts = intArrayOf(80, 443, 22, 53, 445, 3389)
    private val sensitivePorts = setOf(22, 445, 3389)
    private val mdnsServiceTypes = listOf("_http._tcp.", "_ssh._tcp.", "_workstation._tcp.", "_ipp._tcp.")
    private val collectorExecutor = Executors.newSingleThreadExecutor()
    private val scanInFlight = AtomicBoolean(false)

    fun collect(
        context: Context,
        sourceNodeId: String,
        publish: (WearCommandReceipt) -> Unit,
    ) {
        val receivedAtMillis = System.currentTimeMillis()
        if (!scanInFlight.compareAndSet(false, true)) {
            publish(
                WearCommandReceipt(
                    action = AuditAction.DEVICE_CENSUS,
                    sourceNodeId = sourceNodeId,
                    receivedAtMillis = receivedAtMillis,
                    statusHeadline = "Subnet Census already running",
                    statusDetail = "Wait for the active subnet sweep to complete before starting another.",
                    severity = AuditSeverity.INFO,
                ),
            )
            return
        }

        val appContext = context.applicationContext
        publish(
            WearCommandReceipt(
                action = AuditAction.DEVICE_CENSUS,
                sourceNodeId = sourceNodeId,
                receivedAtMillis = receivedAtMillis,
                statusHeadline = "Subnet Census running",
                statusDetail = "Preparing authorized local subnet discovery on the handset.",
                evidenceLines = listOf("Collector mode: bounded TCP reachability + mDNS service discovery"),
                severity = AuditSeverity.INFO,
            ),
        )

        collectorExecutor.execute {
            try {
                performCensus(appContext, sourceNodeId, receivedAtMillis, publish)
            } catch (throwable: Throwable) {
                publish(
                    WearCommandReceipt.error(
                        action = AuditAction.DEVICE_CENSUS,
                        sourceNodeId = sourceNodeId,
                        receivedAtMillis = System.currentTimeMillis(),
                        headline = "Subnet Census failed",
                        detail = throwable.message ?: throwable.javaClass.simpleName,
                    ),
                )
            } finally {
                scanInFlight.set(false)
            }
        }
    }

    private fun performCensus(
        context: Context,
        sourceNodeId: String,
        receivedAtMillis: Long,
        publish: (WearCommandReceipt) -> Unit,
    ) {
        val connectivityManager = context.getSystemService(ConnectivityManager::class.java)
        if (connectivityManager == null) {
            publish(WearCommandReceipt.error(AuditAction.DEVICE_CENSUS, sourceNodeId, receivedAtMillis, "Network services unavailable", "The handset could not access Android connectivity services."))
            return
        }

        val activeNetwork = connectivityManager.activeNetwork
        if (activeNetwork == null) {
            publish(WearCommandReceipt.error(AuditAction.DEVICE_CENSUS, sourceNodeId, receivedAtMillis, "No active network", "The handset does not currently expose an active network handle for Subnet Census."))
            return
        }

        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork)
        if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) {
            publish(WearCommandReceipt.error(AuditAction.DEVICE_CENSUS, sourceNodeId, receivedAtMillis, "No active Wi-Fi session", "Subnet Census requires the phone to be attached to the target Wi-Fi network."))
            return
        }

        val linkProperties = connectivityManager.getLinkProperties(activeNetwork)
        val subnet = resolveSubnet(linkProperties)
        if (subnet == null) {
            publish(WearCommandReceipt.error(AuditAction.DEVICE_CENSUS, sourceNodeId, receivedAtMillis, "Subnet unavailable", "The phone could not determine an IPv4 subnet for the active Wi-Fi network."))
            return
        }

        val candidateHosts = enumerateHosts(subnet)
        if (candidateHosts.isEmpty()) {
            publish(WearCommandReceipt.error(AuditAction.DEVICE_CENSUS, sourceNodeId, receivedAtMillis, "No hosts to scan", "The current subnet did not expose a usable host range."))
            return
        }

        val authState = AuditAuthorizationStore.currentState(context)
        publish(
            WearCommandReceipt(
                action = AuditAction.DEVICE_CENSUS,
                sourceNodeId = sourceNodeId,
                receivedAtMillis = receivedAtMillis,
                statusHeadline = "Subnet Census running",
                statusDetail = "Probing ${candidateHosts.size} local addresses on ${subnet.cidrLabel}.",
                evidenceLines = listOf(
                    "Authorization: ${authState.displayScopeLabel}",
                    "Subnet scope: ${subnet.cidrLabel}",
                    "Phone address: ${subnet.localAddress.hostAddress}",
                    "Discovery methods: TCP reachability + mDNS/Bonjour",
                ),
                severity = AuditSeverity.INFO,
            ),
        )

        val discoveredMdnsServices = ConcurrentHashMap.newKeySet<String>()
        val mdnsHandle = startMdnsDiscovery(context, discoveredMdnsServices)

        val executor = Executors.newFixedThreadPool(THREAD_COUNT)
        try {
            val reachableHosts = executor.invokeAll(
                candidateHosts.map { host ->
                    Callable { probeHost(host) }
                },
                AWAIT_SECONDS,
                TimeUnit.SECONDS,
            ).mapNotNull { future ->
                if (future.isCancelled) {
                    null
                } else {
                    runCatching { future.get() }.getOrNull()
                }
            }
                .filter { it.reachable }
                .sortedWith(compareByDescending<HostProbeResult> { it.openPorts.size }.thenBy { it.address })

            val currentHostSet = reachableHosts.map { it.address }.toSet()
            val activeBaseline = SiteSnapshotStore.currentBaseline()
            val subnetDiff = activeBaseline?.let { SiteSnapshotStore.diffSubnet(it, currentHostSet) }
            SiteSnapshotStore.recordSubnet(currentHostSet)

            val hostsWithSensitivePorts = reachableHosts.count { host ->
                host.openPorts.any { it in sensitivePorts }
            }
            val newHostsCount = subnetDiff?.newHosts?.size ?: 0
            val severity = when {
                newHostsCount > 0 && hostsWithSensitivePorts > 0 -> AuditSeverity.HIGH
                newHostsCount > 0 || hostsWithSensitivePorts > 0 -> AuditSeverity.MEDIUM
                reachableHosts.isNotEmpty() -> AuditSeverity.LOW
                else -> AuditSeverity.INFO
            }

            val watchHighlights = buildList {
                if (subnetDiff != null) {
                    if (subnetDiff.newHosts.isNotEmpty()) {
                        add("NEW HOSTS (+${subnetDiff.newHosts.size}): ${subnetDiff.newHosts.take(2).joinToString(", ")}")
                    } else {
                        add("Diff: no new subnet hosts")
                    }
                }
                reachableHosts.take(3).forEach { host ->
                    val ports = if (host.openPorts.isEmpty()) "alive" else host.openPorts.joinToString(",")
                    add("${host.address} ($ports)")
                }
            }

            val evidenceLines = buildList {
                add("Authorization: ${authState.displayScopeLabel}")
                add("Scope: ${subnet.cidrLabel} (probed ${candidateHosts.size} addresses)")
                add("Local address: ${subnet.localAddress.hostAddress}")
                add("Reachable hosts: ${reachableHosts.size} (admin/SMB/RDP ports on $hostsWithSensitivePorts)")
                if (subnetDiff != null) {
                    add("Baseline diff: +${subnetDiff.newHosts.size} new hosts, -${subnetDiff.disappearedHosts.size} gone")
                    if (subnetDiff.newHosts.isNotEmpty()) {
                        add("New hosts: ${subnetDiff.newHosts.take(6).joinToString(", ")}")
                    }
                }
                add("mDNS services advertised: ${discoveredMdnsServices.size}")
                reachableHosts.take(10).forEachIndexed { index, host ->
                    val portsLabel = if (host.openPorts.isEmpty()) {
                        "TCP-RST alive"
                    } else {
                        "open: ${host.openPorts.joinToString(",")}"
                    }
                    val hostTag = host.hostname?.let { " ($it)" }.orEmpty()
                    add("${index + 1}. ${host.address}$hostTag | $portsLabel | ${host.latencyLabel}")
                }
                if (reachableHosts.size > 10) {
                    add("+${reachableHosts.size - 10} more reachable hosts")
                }
                if (discoveredMdnsServices.isNotEmpty()) {
                    add("mDNS sample: ${discoveredMdnsServices.sorted().take(5).joinToString(", ")}")
                }
            }

            val headline = if (newHostsCount > 0) {
                "+$newHostsCount new host(s) (${reachableHosts.size} total)"
            } else {
                "${reachableHosts.size} reachable hosts observed"
            }

            publish(
                WearCommandReceipt(
                    action = AuditAction.DEVICE_CENSUS,
                    sourceNodeId = sourceNodeId,
                    receivedAtMillis = System.currentTimeMillis(),
                    statusHeadline = headline,
                    statusDetail = "Scanned ${candidateHosts.size} addresses on ${subnet.cidrLabel}; $hostsWithSensitivePorts expose admin ports.",
                    evidenceLines = evidenceLines,
                    watchHighlights = watchHighlights.take(4),
                    severity = severity,
                ),
            )
        } finally {
            stopMdnsDiscovery(mdnsHandle)
            executor.shutdownNow()
        }
    }

    private fun startMdnsDiscovery(
        context: Context,
        discoveredServices: MutableSet<String>,
    ): MdnsDiscoveryHandle? {
        val nsdManager = context.getSystemService(NsdManager::class.java) ?: return null
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()
        mdnsServiceTypes.forEach { serviceType ->
            val listener = object : NsdManager.DiscoveryListener {
                override fun onStartDiscoveryFailed(type: String, errorCode: Int) = Unit
                override fun onStopDiscoveryFailed(type: String, errorCode: Int) = Unit
                override fun onDiscoveryStarted(type: String) = Unit
                override fun onDiscoveryStopped(type: String) = Unit
                override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    val label = "${serviceInfo.serviceName} (${serviceInfo.serviceType.trimEnd('.')})"
                    discoveredServices.add(label)
                }
            }
            runCatching {
                nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
                listeners.add(listener)
            }
        }
        return MdnsDiscoveryHandle(nsdManager, listeners)
    }

    private fun stopMdnsDiscovery(handle: MdnsDiscoveryHandle?) {
        if (handle == null) return
        handle.listeners.forEach { listener ->
            runCatching { handle.nsdManager.stopServiceDiscovery(listener) }
        }
    }

    private fun resolveSubnet(linkProperties: LinkProperties?): SubnetInfo? {
        val ipv4Address = linkProperties?.linkAddresses
            ?.firstOrNull { linkAddress -> linkAddress.address is Inet4Address }
            ?: return null

        val address = ipv4Address.address as Inet4Address
        val prefixLength = ipv4Address.prefixLength.coerceIn(16, 30)
        return SubnetInfo(address, prefixLength)
    }

    internal fun enumerateHosts(subnet: SubnetInfo): List<InetAddress> {
        val hostBits = 32 - subnet.prefixLength
        val totalAddresses = 1 shl hostBits
        if (totalAddresses <= 2) return emptyList()

        val networkBase = subnet.networkBase
        val firstHost = networkBase + 1
        val lastHost = networkBase + totalAddresses - 2
        val selfAddress = ipv4ToInt(subnet.localAddress)

        // For /24 and smaller subnets, scan all usable hosts; for larger subnets, scan gateway + window centered on local IP.
        val maxHosts = if (hostBits <= 8) totalAddresses - 2 else MAX_HOSTS_LARGE_SUBNET
        val selected = LinkedHashSet<Int>(maxHosts.coerceAtMost(254))

        if (firstHost != selfAddress) {
            selected.add(firstHost)
        }

        if (hostBits <= 8) {
            for (addr in firstHost..lastHost) {
                if (addr != selfAddress) {
                    selected.add(addr)
                }
            }
        } else {
            var delta = 1
            while (selected.size < maxHosts && (selfAddress - delta >= firstHost || selfAddress + delta <= lastHost)) {
                val lower = selfAddress - delta
                if (lower in firstHost..lastHost && lower != selfAddress) {
                    selected.add(lower)
                }
                if (selected.size >= maxHosts) break

                val upper = selfAddress + delta
                if (upper in firstHost..lastHost && upper != selfAddress) {
                    selected.add(upper)
                }
                delta++
            }
        }

        return selected.map(::intToInet4Address)
    }

    private fun probeHost(host: InetAddress): HostProbeResult {
        val start = System.nanoTime()
        val openPorts = mutableListOf<Int>()
        var rstAlive = false

        for (port in probePorts) {
            when (probeTcpPort(host, port)) {
                PortProbeState.OPEN -> openPorts.add(port)
                PortProbeState.REFUSED_ALIVE -> rstAlive = true
                PortProbeState.NO_REPLY -> Unit
            }
        }

        val reachable = openPorts.isNotEmpty() || rstAlive
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start).coerceAtLeast(1L)
        val ipString = host.hostAddress ?: "Unknown"
        val hostname = if (reachable) {
            runCatching { host.canonicalHostName }
                .getOrNull()
                ?.takeIf { it.isNotBlank() && it != ipString }
        } else {
            null
        }

        return HostProbeResult(
            address = ipString,
            hostname = hostname,
            reachable = reachable,
            openPorts = openPorts,
            latencyLabel = if (reachable) "${elapsedMs} ms" else "No reply",
        )
    }

    private fun probeTcpPort(host: InetAddress, port: Int): PortProbeState {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), HOST_TIMEOUT_MS)
            }
            PortProbeState.OPEN
        } catch (_: ConnectException) {
            PortProbeState.REFUSED_ALIVE
        } catch (_: SocketTimeoutException) {
            PortProbeState.NO_REPLY
        } catch (_: IOException) {
            PortProbeState.NO_REPLY
        } catch (_: SecurityException) {
            PortProbeState.NO_REPLY
        }
    }

    internal fun ipv4ToInt(address: Inet4Address): Int {
        val bytes = address.address
        return ((bytes[0].toInt() and 0xFF) shl 24) or
            ((bytes[1].toInt() and 0xFF) shl 16) or
            ((bytes[2].toInt() and 0xFF) shl 8) or
            (bytes[3].toInt() and 0xFF)
    }

    private fun intToInet4Address(value: Int): InetAddress {
        return InetAddress.getByAddress(
            byteArrayOf(
                ((value shr 24) and 0xFF).toByte(),
                ((value shr 16) and 0xFF).toByte(),
                ((value shr 8) and 0xFF).toByte(),
                (value and 0xFF).toByte(),
            ),
        )
    }

    private enum class PortProbeState {
        OPEN,
        REFUSED_ALIVE,
        NO_REPLY,
    }

    private data class MdnsDiscoveryHandle(
        val nsdManager: NsdManager,
        val listeners: List<NsdManager.DiscoveryListener>,
    )

    private data class HostProbeResult(
        val address: String,
        val hostname: String?,
        val reachable: Boolean,
        val openPorts: List<Int>,
        val latencyLabel: String,
    )

    internal data class SubnetInfo(
        val localAddress: Inet4Address,
        val prefixLength: Int,
    ) {
        val networkBase: Int = ipv4ToInt(localAddress) and prefixMask(prefixLength)
        val cidrLabel: String = "${localAddress.hostAddress}/$prefixLength"
    }

    private fun prefixMask(prefixLength: Int): Int {
        return if (prefixLength == 0) 0 else -1 shl (32 - prefixLength)
    }
}
