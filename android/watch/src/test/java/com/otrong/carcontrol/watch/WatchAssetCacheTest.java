package com.otrong.carcontrol.watch;

import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class WatchAssetCacheTest {
    @Test
    public void validChunkRequiresMatchingHashSequenceTotalAndNonEmptyPayload() {
        assertTrue(WatchAssetCache.validChunk("abc123", 0, 3, "abc123", 0, 3, "YWJj"));
        assertTrue(WatchAssetCache.validChunk("abc123", 2, 3, "abc123", 2, 3, "ZGVm"));
        assertFalse(WatchAssetCache.validChunk("", 0, 1, "", 0, 1, "YWJj"));
        assertFalse(WatchAssetCache.validChunk("abc123", 0, 3, "wrong", 0, 3, "YWJj"));
        assertFalse(WatchAssetCache.validChunk("abc123", 1, 3, "abc123", 0, 3, "YWJj"));
        assertFalse(WatchAssetCache.validChunk("abc123", 0, 3, "abc123", 0, 4, "YWJj"));
        assertFalse(WatchAssetCache.validChunk("abc123", 0, 3, "abc123", 0, 3, ""));
    }

    @Test
    public void selectEvictionVictimPrefersUnreferencedOldestHashBeforeActiveIcons() {
        List<String> order = List.of("active_lock", "stale_climate", "stale_trunk", "active_find");
        Set<String> active = Set.of("active_lock", "active_find");
        assertEquals("stale_climate", WatchAssetCache.selectEvictionVictim(order, active));
    }

    @Test
    public void selectEvictionVictimFallsBackToLeastRecentWhenAllHashesAreActive() {
        List<String> order = List.of("h1", "h2", "h3");
        assertEquals("h1", WatchAssetCache.selectEvictionVictim(order, Set.of("h1", "h2", "h3")));
        assertNull(WatchAssetCache.selectEvictionVictim(List.of(), Set.of()));
    }

    @Test
    public void matchesCachedBrandOnlyReusesRealCarImageFromSameBrand() {
        assertTrue(WatchAssetCache.matchesCachedBrand("GALAXY", "GALAXY"));
        assertTrue(WatchAssetCache.matchesCachedBrand("LYNKCO", "LYNKCO"));
        assertFalse(WatchAssetCache.matchesCachedBrand("CHANGAN", "GALAXY"));
        assertFalse(WatchAssetCache.matchesCachedBrand("", "GALAXY"));
        assertFalse(WatchAssetCache.matchesCachedBrand(null, "GALAXY"));
        assertFalse(WatchAssetCache.matchesCachedBrand("GALAXY", null));
    }

    @Test
    public void multiBrandCarImageIndexMigratesLegacyPrefsAndEvictsLeastRecentBrand() {
        var index = WatchAssetCache.parseCarImageIndex("", "ZEEKR", "z01", "/files/car_z01.png");
        assertEquals(1, index.size());
        assertEquals("z01", index.get("ZEEKR").hash());

        assertTrue(WatchAssetCache.recordBrandCarEntry(index, "ONVO", "o01", "/files/car_o01.png", 4).isEmpty());
        assertTrue(WatchAssetCache.recordBrandCarEntry(index, "CHERY", "c01", "/files/car_c01.png", 4).isEmpty());
        assertTrue(WatchAssetCache.recordBrandCarEntry(index, "BYD", "b01", "/files/car_b01.png", 4).isEmpty());
        // Refreshing ZEEKR promotes it to most-recently-used and deletes its superseded file
        assertEquals(List.of("/files/car_z01.png"),
                WatchAssetCache.recordBrandCarEntry(index, "ZEEKR", "z02", "/files/car_z02.png", 4));
        // Inserting a 5th brand evicts ONVO (now least-recently-used) while keeping ZEEKR
        assertEquals(List.of("/files/car_o01.png"),
                WatchAssetCache.recordBrandCarEntry(index, "ARCFOX", "a01", "/files/car_a01.png", 4));
        assertFalse(index.containsKey("ONVO"));
        assertEquals("z02", index.get("ZEEKR").hash());
        assertEquals(4, index.size());
    }
}
