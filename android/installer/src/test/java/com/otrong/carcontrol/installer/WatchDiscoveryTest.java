package com.otrong.carcontrol.installer;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class WatchDiscoveryTest {
    @Test
    public void prefersLocalIpv4OverIpv6AndRejectsPublicAndOwnPhoneIps() throws Exception {
        InetAddress publicV4 = InetAddress.getByName("8.8.8.8");
        InetAddress localV6 = InetAddress.getByName("fe80::1");
        InetAddress ownPhoneV4 = InetAddress.getByName("192.168.43.1");
        InetAddress watchV4 = InetAddress.getByName("192.168.43.128");

        assertEquals("192.168.31.88", WatchDiscovery.selectLocalIp(
                Arrays.asList(publicV4, localV6, InetAddress.getByName("192.168.31.88"))));
        assertEquals("fe80:0:0:0:0:0:0:1", WatchDiscovery.selectLocalIp(Arrays.asList(publicV4, localV6)));
        assertNull(WatchDiscovery.selectLocalIp(Collections.singletonList(publicV4)));
        assertNull(WatchDiscovery.selectLocalIp(Collections.<InetAddress>emptyList()));

        // Self-IP exclusion prevents accidentally targeting host phone wireless debugging
        Set<String> excludedOwn = Collections.singleton("192.168.43.1");
        assertNull(WatchDiscovery.selectLocalIp(Collections.singletonList(ownPhoneV4), excludedOwn));
        assertEquals("192.168.43.128",
                WatchDiscovery.selectLocalIp(Arrays.asList(ownPhoneV4, watchV4), excludedOwn));
    }

    @Test
    public void identifiesHotspotAndLanInterfacesWhileExcludingCellularAndVpnTunnels() {
        assertTrue(WatchDiscovery.isCandidateLanInterfaceName("wlan0"));
        assertTrue(WatchDiscovery.isCandidateLanInterfaceName("wlan1"));
        assertTrue(WatchDiscovery.isCandidateLanInterfaceName("ap0"));
        assertTrue(WatchDiscovery.isCandidateLanInterfaceName("swlan0"));
        assertTrue(WatchDiscovery.isCandidateLanInterfaceName("softap0"));
        assertTrue(WatchDiscovery.isCandidateLanInterfaceName("rndis0"));

        assertFalse(WatchDiscovery.isCandidateLanInterfaceName("lo"));
        assertFalse(WatchDiscovery.isCandidateLanInterfaceName("rmnet_data0"));
        assertFalse(WatchDiscovery.isCandidateLanInterfaceName("ccmni1"));
        assertFalse(WatchDiscovery.isCandidateLanInterfaceName("tun0"));
        assertFalse(WatchDiscovery.isCandidateLanInterfaceName("ppp0"));
        assertFalse(WatchDiscovery.isCandidateLanInterfaceName(""));
    }

    @Test
    public void generates253PrivateSubnetCandidatesExcludingHostIp() {
        List<String> candidates = WatchDiscovery.generateSubnetCandidatesForHostIpv4(
                "192.168.43.1", Collections.singleton("192.168.43.1"));
        assertEquals(253, candidates.size());
        assertFalse(candidates.contains("192.168.43.1"));
        assertTrue(candidates.contains("192.168.43.2"));
        assertTrue(candidates.contains("192.168.43.254"));

        assertTrue(WatchDiscovery.generateSubnetCandidatesForHostIpv4(
                "8.8.8.8", Collections.<String>emptySet()).isEmpty());
    }

    @Test
    public void buildsQuAndQmDnsSdQueriesAndParsesDualPortTlsLegacyAndIpv6Records() throws Exception {
        byte[] quQuery = WatchDiscovery.buildDnsSdPtrQuery(
                true, WatchDiscovery.PAIRING_FQDN, WatchDiscovery.CONNECT_FQDN, WatchDiscovery.LEGACY_CONNECT_FQDN);
        byte[] qmQuery = WatchDiscovery.buildDnsSdPtrQuery(
                false, WatchDiscovery.PAIRING_FQDN, WatchDiscovery.CONNECT_FQDN);
        assertTrue(quQuery.length > 32);
        assertEquals(0, quQuery[2] & 0x80); // QR = 0 (query)
        assertEquals(3, ((quQuery[4] & 0xff) << 8) | (quQuery[5] & 0xff)); // QDCOUNT = 3
        // Last 2 bytes of the final question must encode QCLASS: 0x8001 (QU) vs 0x0001 (QM)
        assertEquals(0x8001, ((quQuery[quQuery.length - 2] & 0xff) << 8) | (quQuery[quQuery.length - 1] & 0xff));
        assertEquals(0x0001, ((qmQuery[qmQuery.length - 2] & 0xff) << 8) | (qmQuery[qmQuery.length - 1] & 0xff));

        // Synthetic mDNS response containing:
        // 1. Pairing SRV (port 41923) -> galaxy-watch.local
        // 2. Connect SRV (port 38511) -> galaxy-watch.local
        // 3. Goodbye SRV with TTL=0 (port 49999) -> must be ignored
        // 4. Legacy _adb._tcp.local SRV (port 5555) -> ticwatch-v6.local (AAAA ULA fd12::88 only)
        // 5. A record for galaxy-watch.local -> 192.168.43.66
        // 6. AAAA record for ticwatch-v6.local -> fd12::88
        ByteArrayOutputStream pkt = new ByteArrayOutputStream();
        pkt.write(new byte[]{0, 0, (byte) 0x84, 0, 0, 0, 0, 6, 0, 0, 0, 0}); // ANCOUNT = 6

        // Record 1: Pairing SRV 41923 (0xA3C3)
        writeDnsLabels(pkt, "adb-sm-r960._adb-tls-pairing._tcp.local");
        pkt.write(new byte[]{0, 33, (byte) 0x80, 1, 0, 0, 0, 120});
        ByteArrayOutputStream srvPair = new ByteArrayOutputStream();
        srvPair.write(new byte[]{0, 0, 0, 0, (byte) 0xA3, (byte) 0xC3});
        int hostV4Offset = pkt.size() + 2 + srvPair.size();
        writeDnsLabels(srvPair, "galaxy-watch.local");
        writeRdata(pkt, srvPair.toByteArray());

        // Record 2: Connect SRV 38511 (0x966F) using pointer to galaxy-watch.local
        writeDnsLabels(pkt, "adb-sm-r960._adb-tls-connect._tcp.local");
        pkt.write(new byte[]{0, 33, (byte) 0x80, 1, 0, 0, 0, 120});
        ByteArrayOutputStream srvConn = new ByteArrayOutputStream();
        srvConn.write(new byte[]{0, 0, 0, 0, (byte) 0x96, (byte) 0x6F});
        srvConn.write(0xc0 | ((hostV4Offset >> 8) & 0x3f));
        srvConn.write(hostV4Offset & 0xff);
        writeRdata(pkt, srvConn.toByteArray());

        // Record 3: Goodbye SRV with TTL=0 -> must be filtered out
        writeDnsLabels(pkt, "stale._adb-tls-pairing._tcp.local");
        pkt.write(new byte[]{0, 33, (byte) 0x80, 1, 0, 0, 0, 0}); // TTL = 0
        ByteArrayOutputStream srvStale = new ByteArrayOutputStream();
        srvStale.write(new byte[]{0, 0, 0, 0, (byte) 0xC3, (byte) 0x4F});
        srvStale.write(0xc0 | ((hostV4Offset >> 8) & 0x3f));
        srvStale.write(hostV4Offset & 0xff);
        writeRdata(pkt, srvStale.toByteArray());

        // Record 4: Legacy _adb._tcp.local SRV 5555 (0x15B3) -> ticwatch-v6.local
        writeDnsLabels(pkt, "ticwatch._adb._tcp.local");
        pkt.write(new byte[]{0, 33, (byte) 0x80, 1, 0, 0, 0, 120});
        ByteArrayOutputStream srvLegacy = new ByteArrayOutputStream();
        srvLegacy.write(new byte[]{0, 0, 0, 0, 0x15, (byte) 0xB3});
        int hostV6Offset = pkt.size() + 2 + srvLegacy.size();
        writeDnsLabels(srvLegacy, "ticwatch-v6.local");
        writeRdata(pkt, srvLegacy.toByteArray());

        // Record 5: A record for galaxy-watch.local -> 192.168.43.66
        pkt.write(0xc0 | ((hostV4Offset >> 8) & 0x3f));
        pkt.write(hostV4Offset & 0xff);
        pkt.write(new byte[]{0, 1, (byte) 0x80, 1, 0, 0, 0, 120, 0, 4});
        pkt.write(new byte[]{(byte) 192, (byte) 168, 43, 66});

        // Record 6: AAAA record for ticwatch-v6.local -> fd12::88
        pkt.write(0xc0 | ((hostV6Offset >> 8) & 0x3f));
        pkt.write(hostV6Offset & 0xff);
        pkt.write(new byte[]{0, 28, (byte) 0x80, 1, 0, 0, 0, 120, 0, 16});
        pkt.write(InetAddress.getByName("fd12::88").getAddress());

        byte[] raw = pkt.toByteArray();
        Set<String> ownIps = new HashSet<String>(Collections.singletonList("192.168.43.1"));
        List<WatchDiscovery.Endpoint> parsed = WatchDiscovery.parseDnsSdResponse(
                raw, raw.length, "192.168.43.66", ownIps);
        assertEquals(3, parsed.size());

        WatchDiscovery.Endpoint pairEp = parsed.get(0);
        assertEquals("adb-sm-r960", pairEp.serviceName());
        assertEquals("192.168.43.66", pairEp.ip());
        assertEquals(41923, pairEp.port());
        assertTrue(pairEp.pairing());

        WatchDiscovery.Endpoint connEp = parsed.get(1);
        assertEquals("adb-sm-r960", connEp.serviceName());
        assertEquals("192.168.43.66", connEp.ip());
        assertEquals(38511, connEp.port());
        assertFalse(connEp.pairing());

        WatchDiscovery.Endpoint legacyV6Ep = parsed.get(2);
        assertEquals("ticwatch", legacyV6Ep.serviceName());
        assertTrue(legacyV6Ep.ip().startsWith("fd12:"));
        assertEquals(5555, legacyV6Ep.port());
        assertFalse(legacyV6Ep.pairing());

        // Self-IP exclusion filters out endpoints belonging to the host phone itself
        Set<String> selfBlocked = new HashSet<String>(Arrays.asList("192.168.43.66", legacyV6Ep.ip()));
        assertTrue(WatchDiscovery.parseDnsSdResponse(raw, raw.length, "192.168.43.66", selfBlocked).isEmpty());
    }

    private static void writeRdata(ByteArrayOutputStream pkt, byte[] rdata) {
        pkt.write((rdata.length >> 8) & 0xff);
        pkt.write(rdata.length & 0xff);
        pkt.write(rdata, 0, rdata.length);
    }

    private static void writeDnsLabels(ByteArrayOutputStream out, String fqdn) throws Exception {
        for (String label : fqdn.split("\\.")) {
            byte[] b = label.getBytes(StandardCharsets.UTF_8);
            out.write(b.length);
            out.write(b);
        }
        out.write(0);
    }
}
