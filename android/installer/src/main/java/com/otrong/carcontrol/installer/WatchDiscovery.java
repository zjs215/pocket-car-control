package com.otrong.carcontrol.installer;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Tri-modal zero-config watch ADB endpoint discovery:
 * 1. System {@link NsdManager} DNS-SD discovery across {@code _adb-tls-pairing._tcp},
 *    {@code _adb-tls-connect._tcp}, and classic {@code _adb._tcp}
 * 2. Direct RFC 6762 {@link MulticastSocket} DNS-SD PTR probing across active Wi-Fi &amp; SoftAP
 *    interfaces using both {@code QU} (unicast-response, works from ephemeral port &amp; bypasses
 *    hotspot multicast-to-client drops) and {@code QM} (joined on {@code 224.0.0.251:5353} to catch
 *    multicast-only replies &amp; unsolicited announcements when opening the watch pairing dialog)
 * 3. Fast 36-thread /24 subnet TCP port-5555 probe (~1.2s) for HarmonyOS 2-4, Wear OS 2, &amp; OTG-activated OPPO watches
 * Strict self-IP filtering prevents accidentally targeting the host phone if wireless debugging is enabled on it.
 */
final class WatchDiscovery {
    static final String PAIRING_SERVICE = "_adb-tls-pairing._tcp.";
    static final String CONNECT_SERVICE = "_adb-tls-connect._tcp.";
    static final String LEGACY_CONNECT_SERVICE = "_adb._tcp.";
    static final String PAIRING_FQDN = "_adb-tls-pairing._tcp.local";
    static final String CONNECT_FQDN = "_adb-tls-connect._tcp.local";
    static final String LEGACY_CONNECT_FQDN = "_adb._tcp.local";
    private static final String MDNS_GROUP = "224.0.0.251";
    private static final int MDNS_PORT = 5353;
    private static final int QCLASS_IN_QM = 0x0001;
    private static final int QCLASS_IN_QU = 0x8001;
    private static final int SUBNET_SCAN_THREADS = 36;
    private static final int SUBNET_CONNECT_TIMEOUT_MS = 180;
    private static final long PERIODIC_MDNS_REFRESH_MS = 4_200L;

    record Endpoint(String serviceName, String ip, int port, boolean pairing) {}

    interface Listener {
        void onEndpointFound(Endpoint endpoint);
        default void onPairingServiceLost(String serviceName) {}
        void onDiscoveryFailed();
    }

    private final Context appContext;
    private final NsdManager nsd;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<PendingResolve> resolveQueue = new ArrayDeque<>();
    private NsdManager.DiscoveryListener pairingDiscovery;
    private NsdManager.DiscoveryListener connectDiscovery;
    private NsdManager.DiscoveryListener legacyAdbDiscovery;
    private ExecutorService backgroundPool;
    private boolean resolving;
    private boolean started;
    private boolean scanMdns = true;
    private boolean scanLegacy5555 = true;
    private int generation;

    private final Runnable periodicMdnsRefresh = new Runnable() {
        @Override
        public void run() {
            int gen;
            boolean doMdns;
            synchronized (WatchDiscovery.this) {
                if (!started) return;
                gen = generation;
                doMdns = scanMdns;
            }
            if (doMdns) {
                triggerMulticastMdnsProbe(gen);
                main.postDelayed(this, PERIODIC_MDNS_REFRESH_MS);
            }
        }
    };

    private record PendingResolve(NsdServiceInfo serviceInfo, boolean pairing) {}

    WatchDiscovery(Context context, Listener listener) {
        this.appContext = context.getApplicationContext();
        this.nsd = (NsdManager) appContext.getSystemService(Context.NSD_SERVICE);
        this.listener = listener;
    }

    synchronized void start() {
        start(true, true);
    }

    synchronized void start(boolean enableMdns, boolean enableLegacy5555) {
        if (started) return;
        started = true;
        scanMdns = enableMdns;
        scanLegacy5555 = enableLegacy5555;
        int gen = ++generation;
        backgroundPool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "pcc-watch-discovery");
            t.setDaemon(true);
            return t;
        });

        boolean nsdStarted = false;
        if (enableMdns && nsd != null) {
            pairingDiscovery = createDiscoveryListener(true, 0);
            connectDiscovery = createDiscoveryListener(false, 1);
            legacyAdbDiscovery = createDiscoveryListener(false, 2);
            try {
                nsd.discoverServices(PAIRING_SERVICE, NsdManager.PROTOCOL_DNS_SD, pairingDiscovery);
                nsd.discoverServices(CONNECT_SERVICE, NsdManager.PROTOCOL_DNS_SD, connectDiscovery);
                nsdStarted = true;
            } catch (RuntimeException unavailable) {
                stopNsdListenersOnly();
            }
            if (nsdStarted) {
                try {
                    nsd.discoverServices(LEGACY_CONNECT_SERVICE, NsdManager.PROTOCOL_DNS_SD, legacyAdbDiscovery);
                } catch (RuntimeException ignored) {
                    legacyAdbDiscovery = null;
                }
            }
        }

        if (enableMdns) {
            triggerMulticastMdnsProbe(gen);
            main.postDelayed(() -> {
                synchronized (WatchDiscovery.this) {
                    if (!started || generation != gen || !scanMdns) return;
                }
                triggerMulticastMdnsProbe(gen);
            }, 950);
            main.postDelayed(periodicMdnsRefresh, PERIODIC_MDNS_REFRESH_MS);
        }
        if (enableLegacy5555) {
            triggerLegacyPort5555Scan(gen);
        }

        if (!nsdStarted && !enableMdns && !enableLegacy5555) {
            stop();
            main.post(listener::onDiscoveryFailed);
        }
    }

    synchronized void restart(boolean enableMdns, boolean enableLegacy5555) {
        stop();
        start(enableMdns, enableLegacy5555);
    }

    synchronized void restart() {
        boolean mdns = scanMdns;
        boolean legacy = scanLegacy5555;
        stop();
        start(mdns, legacy);
    }

    synchronized void stop() {
        started = false;
        generation++;
        main.removeCallbacksAndMessages(null);
        resolveQueue.clear();
        resolving = false;
        stopNsdListenersOnly();
        if (backgroundPool != null) {
            backgroundPool.shutdownNow();
            backgroundPool = null;
        }
    }

    private void stopNsdListenersOnly() {
        stopListener(pairingDiscovery);
        stopListener(connectDiscovery);
        stopListener(legacyAdbDiscovery);
        pairingDiscovery = null;
        connectDiscovery = null;
        legacyAdbDiscovery = null;
    }

    private void stopListener(NsdManager.DiscoveryListener discovery) {
        if (discovery == null || nsd == null) return;
        try {
            nsd.stopServiceDiscovery(discovery);
        } catch (IllegalArgumentException ignored) {
            // Discovery may already be stopped or never started.
        }
    }

    private void emitEndpoint(int expectedGen, Endpoint endpoint) {
        if (endpoint == null) return;
        main.post(() -> {
            synchronized (WatchDiscovery.this) {
                if (!started || generation != expectedGen) return;
            }
            listener.onEndpointFound(endpoint);
        });
    }

    private void emitPairingLost(int expectedGen, String serviceName) {
        main.post(() -> {
            synchronized (WatchDiscovery.this) {
                if (!started || generation != expectedGen) return;
            }
            listener.onPairingServiceLost(serviceName == null ? "" : serviceName);
        });
    }

    private void triggerMulticastMdnsProbe(int gen) {
        ExecutorService pool;
        synchronized (this) {
            pool = backgroundPool;
            if (!started || pool == null) return;
        }
        pool.execute(() -> runMulticastMdnsProbe(gen));
    }

    private void runMulticastMdnsProbe(int gen) {
        Set<String> ownIps = collectOwnLocalIps();
        List<NetworkInterface> interfaces = listCandidateLanInterfaces();
        if (interfaces.isEmpty()) return;

        WifiManager wifi = (WifiManager) appContext.getSystemService(Context.WIFI_SERVICE);
        WifiManager.MulticastLock lock = null;
        if (wifi != null) {
            try {
                lock = wifi.createMulticastLock("pcc-watch-mdns");
                lock.setReferenceCounted(false);
                lock.acquire();
            } catch (RuntimeException ignored) {
                lock = null;
            }
        }
        try {
            byte[] quQuery = buildDnsSdPtrQuery(true, PAIRING_FQDN, CONNECT_FQDN, LEGACY_CONNECT_FQDN);
            byte[] qmQuery = buildDnsSdPtrQuery(false, PAIRING_FQDN, CONNECT_FQDN, LEGACY_CONNECT_FQDN);
            InetAddress group = InetAddress.getByName(MDNS_GROUP);
            for (NetworkInterface nif : interfaces) {
                synchronized (this) {
                    if (!started || generation != gen) return;
                }
                probeInterfaceUnicastAndMulticast(gen, nif, group, quQuery, qmQuery, ownIps);
            }
        } catch (IOException ignored) {
        } finally {
            if (lock != null && lock.isHeld()) {
                try {
                    lock.release();
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private void probeInterfaceUnicastAndMulticast(int gen, NetworkInterface nif, InetAddress group,
                                                   byte[] quQuery, byte[] qmQuery, Set<String> ownIps) {
        MulticastSocket groupSocket = null;
        InetSocketAddress groupAddr = new InetSocketAddress(group, MDNS_PORT);
        boolean joinedGroup = false;
        try (MulticastSocket quSocket = new MulticastSocket(null)) {
            quSocket.setReuseAddress(true);
            quSocket.bind(new InetSocketAddress(0));
            quSocket.setNetworkInterface(nif);
            quSocket.setTimeToLive(255);
            quSocket.setSoTimeout(260);
            quSocket.send(new DatagramPacket(quQuery, quQuery.length, group, MDNS_PORT));

            try {
                groupSocket = new MulticastSocket(null);
                groupSocket.setReuseAddress(true);
                groupSocket.bind(new InetSocketAddress(MDNS_PORT));
                groupSocket.setNetworkInterface(nif);
                groupSocket.setTimeToLive(255);
                groupSocket.setSoTimeout(260);
                groupSocket.joinGroup(groupAddr, nif);
                joinedGroup = true;
                groupSocket.send(new DatagramPacket(qmQuery, qmQuery.length, group, MDNS_PORT));
            } catch (IOException | RuntimeException ignored) {
                if (groupSocket != null) {
                    try {
                        groupSocket.close();
                    } catch (RuntimeException ignoredClose) {
                    }
                    groupSocket = null;
                }
            }

            long deadline = System.currentTimeMillis() + 950;
            byte[] buf = new byte[2048];
            while (System.currentTimeMillis() < deadline) {
                synchronized (this) {
                    if (!started || generation != gen) break;
                }
                boolean receivedAny = receiveAndEmitFromSocket(gen, quSocket, buf, ownIps);
                if (groupSocket != null) {
                    receivedAny |= receiveAndEmitFromSocket(gen, groupSocket, buf, ownIps);
                }
                if (!receivedAny && System.currentTimeMillis() + 260 >= deadline) {
                    break;
                }
            }
        } catch (IOException | RuntimeException ignored) {
        } finally {
            if (groupSocket != null) {
                if (joinedGroup) {
                    try {
                        groupSocket.leaveGroup(groupAddr, nif);
                    } catch (IOException | RuntimeException ignored) {
                    }
                }
                try {
                    groupSocket.close();
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private boolean receiveAndEmitFromSocket(int gen, MulticastSocket socket, byte[] buf, Set<String> ownIps) {
        DatagramPacket resp = new DatagramPacket(buf, buf.length);
        try {
            socket.receive(resp);
        } catch (IOException timeout) {
            return false;
        }
        String senderIp = validLocalIp(resp.getAddress(), ownIps);
        for (Endpoint ep : parseDnsSdResponse(resp.getData(), resp.getLength(), senderIp, ownIps)) {
            emitEndpoint(gen, ep);
        }
        return true;
    }

    private void triggerLegacyPort5555Scan(int gen) {
        ExecutorService outerPool;
        synchronized (this) {
            outerPool = backgroundPool;
            if (!started || outerPool == null) return;
        }
        outerPool.execute(() -> {
            Set<String> ownIps = collectOwnLocalIps();
            List<String> targets = collectSubnetScanCandidates(ownIps);
            if (targets.isEmpty()) return;
            ExecutorService scanPool = Executors.newFixedThreadPool(SUBNET_SCAN_THREADS, r -> {
                Thread t = new Thread(r, "pcc-5555-probe");
                t.setDaemon(true);
                return t;
            });
            try {
                List<Future<?>> futures = new ArrayList<>(targets.size());
                for (String targetIp : targets) {
                    futures.add(scanPool.submit(() -> {
                        synchronized (WatchDiscovery.this) {
                            if (!started || generation != gen) return;
                        }
                        try (Socket socket = new Socket()) {
                            socket.connect(new InetSocketAddress(targetIp, WatchAdb.LEGACY_ADB_PORT),
                                    SUBNET_CONNECT_TIMEOUT_MS);
                            emitEndpoint(gen, new Endpoint("legacy-5555", targetIp, WatchAdb.LEGACY_ADB_PORT, false));
                        } catch (IOException ignored) {
                        }
                    }));
                }
                for (Future<?> f : futures) {
                    try {
                        f.get(3, TimeUnit.SECONDS);
                    } catch (Exception ignored) {
                    }
                }
            } finally {
                scanPool.shutdownNow();
            }
        });
    }

    private NsdManager.DiscoveryListener createDiscoveryListener(boolean pairing, int slot) {
        final int listenerGen;
        synchronized (this) {
            listenerGen = generation;
        }
        return new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                synchronized (WatchDiscovery.this) {
                    if (slot == 0) pairingDiscovery = null;
                    else if (slot == 1) connectDiscovery = null;
                    else legacyAdbDiscovery = null;
                }
            }

            @Override public void onStopDiscoveryFailed(String serviceType, int errorCode) {}

            @Override public void onDiscoveryStarted(String serviceType) {}

            @Override public void onDiscoveryStopped(String serviceType) {}

            @Override public void onServiceFound(NsdServiceInfo serviceInfo) {
                enqueueResolve(serviceInfo, pairing);
            }

            @Override public void onServiceLost(NsdServiceInfo serviceInfo) {
                if (pairing && serviceInfo != null) {
                    emitPairingLost(listenerGen, serviceInfo.getServiceName());
                }
            }
        };
    }

    private synchronized void enqueueResolve(NsdServiceInfo serviceInfo, boolean pairing) {
        if (!started || nsd == null) return;
        resolveQueue.addLast(new PendingResolve(serviceInfo, pairing));
        if (!resolving) drainResolveQueue();
    }

    @SuppressWarnings("deprecation")
    private synchronized void drainResolveQueue() {
        if (!started || nsd == null || resolving) return;
        PendingResolve next = resolveQueue.pollFirst();
        if (next == null) return;
        resolving = true;
        int gen = generation;
        try {
            nsd.resolveService(next.serviceInfo(), new NsdManager.ResolveListener() {
                @Override public void onResolveFailed(NsdServiceInfo info, int errorCode) {
                    onResolveFinished();
                }

                @Override public void onServiceResolved(NsdServiceInfo info) {
                    Endpoint endpoint = extractEndpoint(info, next.pairing(), collectOwnLocalIps());
                    if (endpoint != null) {
                        emitEndpoint(gen, endpoint);
                    }
                    onResolveFinished();
                }
            });
        } catch (IllegalArgumentException invalid) {
            onResolveFinished();
        }
    }

    private synchronized void onResolveFinished() {
        resolving = false;
        drainResolveQueue();
    }

    @SuppressWarnings("deprecation")
    private static Endpoint extractEndpoint(NsdServiceInfo info, boolean pairing, Set<String> ownIps) {
        List<InetAddress> addresses = new ArrayList<>(4);
        if (Build.VERSION.SDK_INT >= 34) {
            List<InetAddress> multi = info.getHostAddresses();
            if (multi != null) {
                addresses.addAll(multi);
            }
        }
        if (addresses.isEmpty()) {
            InetAddress host = info.getHost();
            if (host != null) {
                addresses.add(host);
            }
        }
        String ip = selectLocalIp(addresses, ownIps);
        int port = info.getPort();
        if (ip == null || port <= 0 || port > 65535) return null;
        return new Endpoint(info.getServiceName(), ip, port, pairing);
    }

    static String selectLocalIp(List<InetAddress> addresses) {
        return selectLocalIp(addresses, Collections.emptySet());
    }

    static String selectLocalIp(List<InetAddress> addresses, Set<String> excludedOwnIps) {
        if (addresses == null || addresses.isEmpty()) return null;
        Set<String> excluded = excludedOwnIps == null ? Collections.emptySet() : excludedOwnIps;
        for (InetAddress address : addresses) {
            if (address instanceof Inet4Address) {
                String valid = validLocalIp(address, excluded);
                if (valid != null) return valid;
            }
        }
        for (InetAddress address : addresses) {
            String valid = validLocalIp(address, excluded);
            if (valid != null) return valid;
        }
        return null;
    }

    private static String validLocalIp(InetAddress address, Set<String> excludedOwnIps) {
        if (address == null || address.isLoopbackAddress()) return null;
        String host = address.getHostAddress();
        if (host == null) return null;
        int zone = host.indexOf('%');
        if (zone > 0) host = host.substring(0, zone);
        try {
            String normalized = WatchAdb.localIp(host);
            return excludedOwnIps != null && excludedOwnIps.contains(normalized) ? null : normalized;
        } catch (IOException ignored) {
            return null;
        }
    }

    static boolean isCandidateLanInterfaceName(String name) {
        if (name == null || name.isEmpty()) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.equals("lo")
                || lower.startsWith("rmnet")
                || lower.startsWith("ccmni")
                || lower.startsWith("tun")
                || lower.startsWith("ppp")
                || lower.startsWith("dummy")
                || lower.startsWith("v4-")
                || lower.startsWith("clat")
                || lower.startsWith("ipsec")) {
            return false;
        }
        return lower.startsWith("wlan")
                || lower.startsWith("ap")
                || lower.startsWith("swlan")
                || lower.startsWith("softap")
                || lower.startsWith("p2p")
                || lower.startsWith("eth")
                || lower.startsWith("rndis")
                || lower.startsWith("ncm")
                || lower.startsWith("bridge");
    }

    private static List<NetworkInterface> listCandidateLanInterfaces() {
        List<NetworkInterface> result = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            if (en == null) return result;
            while (en.hasMoreElements()) {
                NetworkInterface nif = en.nextElement();
                if (!nif.isUp() || nif.isLoopback() || !isCandidateLanInterfaceName(nif.getName())) continue;
                boolean hasLocalIp = false;
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if ((addr instanceof Inet4Address && addr.isSiteLocalAddress())
                            || addr.isLinkLocalAddress()) {
                        hasLocalIp = true;
                        break;
                    }
                }
                if (hasLocalIp) result.add(nif);
            }
        } catch (IOException ignored) {
        }
        return result;
    }

    private static Set<String> collectOwnLocalIps() {
        Set<String> own = new HashSet<>();
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            if (en == null) return own;
            while (en.hasMoreElements()) {
                NetworkInterface nif = en.nextElement();
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    String host = addr.getHostAddress();
                    if (host == null) continue;
                    int zone = host.indexOf('%');
                    if (zone > 0) host = host.substring(0, zone);
                    own.add(host);
                }
            }
        } catch (IOException ignored) {
        }
        return own;
    }

    static List<String> generateSubnetCandidatesForHostIpv4(String ownIpv4, Set<String> excludedOwnIps) {
        if (ownIpv4 == null || !ownIpv4.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) return Collections.emptyList();
        String[] parts = ownIpv4.split("\\.");
        int a = Integer.parseInt(parts[0]);
        int b = Integer.parseInt(parts[1]);
        boolean privateV4 = a == 10 || (a == 172 && b >= 16 && b <= 31) || (a == 192 && b == 168);
        if (!privateV4) return Collections.emptyList();
        String prefix = parts[0] + "." + parts[1] + "." + parts[2] + ".";
        List<String> list = new ArrayList<>(253);
        for (int host = 1; host <= 254; host++) {
            String candidate = prefix + host;
            if (candidate.equals(ownIpv4)) continue;
            if (excludedOwnIps != null && excludedOwnIps.contains(candidate)) continue;
            list.add(candidate);
        }
        return list;
    }

    private static List<String> collectSubnetScanCandidates(Set<String> ownIps) {
        Set<String> ordered = new LinkedHashSet<>();
        int subnetsAdded = 0;
        for (NetworkInterface nif : listCandidateLanInterfaces()) {
            Enumeration<InetAddress> addrs = nif.getInetAddresses();
            while (addrs.hasMoreElements()) {
                InetAddress addr = addrs.nextElement();
                if (addr instanceof Inet4Address && addr.isSiteLocalAddress()) {
                    List<String> sub = generateSubnetCandidatesForHostIpv4(addr.getHostAddress(), ownIps);
                    if (!sub.isEmpty()) {
                        ordered.addAll(sub);
                        subnetsAdded++;
                        if (subnetsAdded >= 2) return new ArrayList<>(ordered);
                    }
                }
            }
        }
        return new ArrayList<>(ordered);
    }

    /** Builds a standard RFC 6762 DNS-SD multicast PTR query packet (defaults to QM multicast response). */
    static byte[] buildDnsSdPtrQuery(String... serviceFqdns) {
        return buildDnsSdPtrQuery(false, serviceFqdns);
    }

    /**
     * Builds an RFC 6762 DNS-SD PTR query packet with either {@code QU} ({@code 0x8001}, unicast-response
     * back to the querying UDP port) or {@code QM} ({@code 0x0001}, multicast response to {@code :5353}).
     */
    static byte[] buildDnsSdPtrQuery(boolean unicastResponse, String... serviceFqdns) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(160);
        // Header: ID=0, Flags=0, QDCOUNT=N, ANCOUNT=0, NSCOUNT=0, ARCOUNT=0
        out.write(0); out.write(0);
        out.write(0); out.write(0);
        int qdCount = serviceFqdns == null ? 0 : serviceFqdns.length;
        out.write((qdCount >> 8) & 0xff); out.write(qdCount & 0xff);
        for (int i = 0; i < 6; i++) out.write(0);
        int qClass = unicastResponse ? QCLASS_IN_QU : QCLASS_IN_QM;
        if (serviceFqdns != null) {
            for (String fqdn : serviceFqdns) {
                for (String label : fqdn.split("\\.")) {
                    if (label.isEmpty()) continue;
                    byte[] bytes = label.getBytes(StandardCharsets.UTF_8);
                    out.write(bytes.length & 0xff);
                    out.write(bytes, 0, bytes.length);
                }
                out.write(0);
                // QTYPE = PTR (12), QCLASS = IN | optional QU bit
                out.write(0); out.write(12);
                out.write((qClass >> 8) & 0xff); out.write(qClass & 0xff);
            }
        }
        return out.toByteArray();
    }

    private record SrvRecord(String instanceName, boolean pairing, int port, String targetHost) {}

    /** Parses mDNS response records (SRV + A + AAAA, with sender-IP fallback) into verified local ADB endpoints. */
    static List<Endpoint> parseDnsSdResponse(byte[] data, int length, String fallbackSenderIp, Set<String> excludedOwnIps) {
        if (data == null || length < 12 || length > data.length) return Collections.emptyList();
        int flags = ((data[2] & 0xff) << 8) | (data[3] & 0xff);
        if ((flags & 0x8000) == 0) return Collections.emptyList(); // Ignore queries; process responses only

        int qdCount = ((data[4] & 0xff) << 8) | (data[5] & 0xff);
        int anCount = ((data[6] & 0xff) << 8) | (data[7] & 0xff);
        int nsCount = ((data[8] & 0xff) << 8) | (data[9] & 0xff);
        int arCount = ((data[10] & 0xff) << 8) | (data[11] & 0xff);
        int totalRecords = anCount + nsCount + arCount;
        if (totalRecords <= 0 || totalRecords > 64) return Collections.emptyList();

        int offset = 12;
        for (int q = 0; q < qdCount; q++) {
            int next = skipDnsName(data, length, offset);
            if (next < 0 || next + 4 > length) return Collections.emptyList();
            offset = next + 4;
        }

        List<SrvRecord> srvs = new ArrayList<>();
        Map<String, String> hostToIpv4 = new HashMap<>();
        Map<String, String> hostToIpv6 = new HashMap<>();

        for (int r = 0; r < totalRecords && offset < length; r++) {
            StringBuilder nameOut = new StringBuilder();
            int afterName = readDnsName(data, length, offset, nameOut, 0);
            if (afterName < 0 || afterName + 10 > length) break;
            String rawName = stripTrailingDot(nameOut.toString());
            String rrName = rawName.toLowerCase(Locale.ROOT);
            int type = ((data[afterName] & 0xff) << 8) | (data[afterName + 1] & 0xff);
            int ttl = ((data[afterName + 4] & 0xff) << 24)
                    | ((data[afterName + 5] & 0xff) << 16)
                    | ((data[afterName + 6] & 0xff) << 8)
                    | (data[afterName + 7] & 0xff);
            int rdLength = ((data[afterName + 8] & 0xff) << 8) | (data[afterName + 9] & 0xff);
            int rdataStart = afterName + 10;
            if (rdLength < 0 || rdataStart + rdLength > length) break;

            if (ttl != 0) { // Ignore mDNS goodbye packets (TTL == 0)
                if (type == 33 && rdLength > 6) { // SRV
                    boolean isPair = rrName.endsWith("." + PAIRING_FQDN);
                    boolean isTlsConnect = rrName.endsWith("." + CONNECT_FQDN);
                    boolean isLegacyConnect = !isPair && !isTlsConnect && rrName.endsWith("." + LEGACY_CONNECT_FQDN);
                    if (isPair || isTlsConnect || isLegacyConnect) {
                        int port = ((data[rdataStart + 4] & 0xff) << 8) | (data[rdataStart + 5] & 0xff);
                        StringBuilder targetHost = new StringBuilder();
                        int tEnd = readDnsName(data, length, rdataStart + 6, targetHost, 0);
                        if (tEnd > 0 && port > 0 && port <= 65535) {
                            String matchedFqdn = isPair ? PAIRING_FQDN
                                    : (isTlsConnect ? CONNECT_FQDN : LEGACY_CONNECT_FQDN);
                            String suffix = "." + matchedFqdn;
                            String instance = rawName.length() > suffix.length()
                                    ? rawName.substring(0, rawName.length() - suffix.length())
                                    : rawName;
                            srvs.add(new SrvRecord(instance, isPair, port,
                                    stripTrailingDot(targetHost.toString()).toLowerCase(Locale.ROOT)));
                        }
                    }
                } else if (type == 1 && rdLength == 4) { // A (IPv4)
                    byte[] ipv4Bytes = new byte[]{
                            data[rdataStart], data[rdataStart + 1], data[rdataStart + 2], data[rdataStart + 3]
                    };
                    try {
                        String valid = validLocalIp(InetAddress.getByAddress(ipv4Bytes), excludedOwnIps);
                        if (valid != null) {
                            hostToIpv4.put(rrName, valid);
                        }
                    } catch (IOException ignored) {
                    }
                } else if (type == 28 && rdLength == 16) { // AAAA (IPv6)
                    byte[] ipv6Bytes = new byte[16];
                    System.arraycopy(data, rdataStart, ipv6Bytes, 0, 16);
                    try {
                        String valid = validLocalIp(InetAddress.getByAddress(ipv6Bytes), excludedOwnIps);
                        if (valid != null) {
                            hostToIpv6.put(rrName, valid);
                        }
                    } catch (IOException ignored) {
                    }
                }
            }
            offset = rdataStart + rdLength;
        }

        if (srvs.isEmpty()) return Collections.emptyList();
        List<Endpoint> endpoints = new ArrayList<>(srvs.size());
        Set<String> dedup = new HashSet<>();
        for (SrvRecord srv : srvs) {
            String ip = hostToIpv4.get(srv.targetHost());
            if (ip == null) {
                ip = hostToIpv6.get(srv.targetHost());
            }
            if (ip == null && fallbackSenderIp != null
                    && (excludedOwnIps == null || !excludedOwnIps.contains(fallbackSenderIp))) {
                ip = fallbackSenderIp;
            }
            if (ip != null) {
                String key = ip + ":" + srv.port() + ":" + srv.pairing();
                if (dedup.add(key)) {
                    endpoints.add(new Endpoint(srv.instanceName(), ip, srv.port(), srv.pairing()));
                }
            }
        }
        return endpoints;
    }

    private static String stripTrailingDot(String name) {
        if (name != null && name.endsWith(".")) {
            return name.substring(0, name.length() - 1);
        }
        return name == null ? "" : name;
    }

    private static int skipDnsName(byte[] data, int length, int offset) {
        StringBuilder ignored = new StringBuilder();
        return readDnsName(data, length, offset, ignored, 0);
    }

    private static int readDnsName(byte[] data, int length, int offset, StringBuilder out, int depth) {
        if (depth > 12 || offset < 0 || offset >= length) return -1;
        int pos = offset;
        while (pos < length) {
            int len = data[pos] & 0xff;
            if (len == 0) {
                return pos + 1;
            }
            if ((len & 0xc0) == 0xc0) {
                if (pos + 1 >= length) return -1;
                int ptr = ((len & 0x3f) << 8) | (data[pos + 1] & 0xff);
                if (readDnsName(data, length, ptr, out, depth + 1) < 0) return -1;
                return pos + 2;
            }
            if ((len & 0xc0) != 0 || pos + 1 + len > length) return -1;
            if (out.length() > 0) out.append('.');
            out.append(new String(data, pos + 1, len, StandardCharsets.UTF_8));
            pos += 1 + len;
        }
        return -1;
    }
}
