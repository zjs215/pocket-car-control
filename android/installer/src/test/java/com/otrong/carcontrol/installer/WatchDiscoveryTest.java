package com.otrong.carcontrol.installer;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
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
                List.of(publicV4, localV6, InetAddress.getByName("192.168.31.88"))));
        assertEquals("fe80:0:0:0:0:0:0:1", WatchDiscovery.selectLocalIp(List.of(publicV4, localV6)));
        assertNull(WatchDiscovery.selectLocalIp(List.of(publicV4)));
        assertNull(WatchDiscovery.selectLocalIp(List.of()));

        // Self-IP exclusion prevents accidentally targeting host phone wireless debugging
        assertNull(WatchDiscovery.selectLocalIp(List.of(ownPhoneV4), Set.of("192.168.43.1")));
        assertEquals("192.168.43.128",
                WatchDiscovery.selectLocalIp(List.of(ownPhoneV4, watchV4), Set.of("192.168.43.1")));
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
                "192.168.43.1", Set.of("192.168.43.1"));
        assertEquals(253, candidates.size());
        assertFalse(candidates.contains("192.168.43.1"));
        assertTrue(candidates.contains("192.168.43.2"));
        assertTrue(candidates.contains("192.168.43.254"));

        assertTrue(WatchDiscovery.generateSubnetCandidatesForHostIpv4("8.8.8.8", Set.of()).isEmpty());
    }

    @Test
    public void buildsAndParsesRfc6762MdnsResponseWithPointerCompressionForHotspotPairing() throws Exception {
        byte[] query = WatchDiscovery.buildDnsSdPtrQuery(
                WatchDiscovery.PAIRING_FQDN, WatchDiscovery.CONNECT_FQDN);
        assertTrue(query.length > 24);
        assertEquals(0, query[2] & 0x80); // QR = 0 (query)
        assertEquals(2, ((query[4] & 0xff) << 8) | (query[5] & 0xff)); // QDCOUNT = 2

        // Build synthetic mDNS response containing SRV (compressed name) + A record for 192.168.43.66:41923
        ByteArrayOutputStream pkt = new ByteArrayOutputStream();
        // Header: ID=0, Flags=0x8400 (response, authoritative), QD=0, AN=2, NS=0, AR=0
        pkt.write(new byte[]{0, 0, (byte) 0x84, 0, 0, 0, 0, 2, 0, 0, 0, 0});

        // Answer 1: SRV for adb-oppo._adb-tls-pairing._tcp.local -> target oppo-watch.local, port 41923 (0xA3C3)
        writeDnsLabels(pkt, "adb-oppo._adb-tls-pairing._tcp.local");
        pkt.write(new byte[]{0, 33, (byte) 0x80, 1, 0, 0, 0, 120}); // TYPE=33(SRV), CLASS=IN|flush, TTL=120
        ByteArrayOutputStream srvData = new ByteArrayOutputStream();
        srvData.write(new byte[]{0, 0, 0, 0, (byte) 0xA3, (byte) 0xC3}); // prio=0, weight=0, port=41923
        int targetOffsetInPacket = pkt.size() + 2 + srvData.size();
        writeDnsLabels(srvData, "oppo-watch.local");
        byte[] srvBytes = srvData.toByteArray();
        pkt.write((srvBytes.length >> 8) & 0xff);
        pkt.write(srvBytes.length & 0xff);
        pkt.write(srvBytes);

        // Answer 2: A record using DNS name compression pointer (0xC000 | targetOffsetInPacket) -> 192.168.43.66
        pkt.write(0xc0 | ((targetOffsetInPacket >> 8) & 0x3f));
        pkt.write(targetOffsetInPacket & 0xff);
        pkt.write(new byte[]{0, 1, (byte) 0x80, 1, 0, 0, 0, 120, 0, 4});
        pkt.write(new byte[]{(byte) 192, (byte) 168, 43, 66});

        byte[] raw = pkt.toByteArray();
        List<WatchDiscovery.Endpoint> parsed = WatchDiscovery.parseDnsSdResponse(
                raw, raw.length, "192.168.43.66", Set.of("192.168.43.1"));
        assertEquals(1, parsed.size());
        WatchDiscovery.Endpoint ep = parsed.get(0);
        assertEquals("adb-oppo", ep.serviceName());
        assertEquals("192.168.43.66", ep.ip());
        assertEquals(41923, ep.port());
        assertTrue(ep.pairing());

        // If the resolved IP belongs to the phone itself, it must be filtered out
        assertTrue(WatchDiscovery.parseDnsSdResponse(
                raw, raw.length, "192.168.43.66", Set.of("192.168.43.66")).isEmpty());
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
