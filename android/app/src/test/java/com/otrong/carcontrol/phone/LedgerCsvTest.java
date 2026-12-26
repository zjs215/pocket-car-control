package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class LedgerCsvTest {
    @Test public void scopeAndBackupPreserveVehicleWithoutReassigningLegacyRows() throws Exception {
        String header = "日期时间,分类,实付金额";
        String row = "2026/12/9 13:39,停车,42.60";
        var old = read(header + "\n" + row, Set.of()).entries().get(0);
        var withEmpty = read(header + ",座驾编号\n" + row + ",", Set.of()).entries().get(0);
        assertEquals(old, withEmpty);
        var scoped = read(header + ",座驾编号\n" + row + ",veh_one", Set.of()).entries().get(0);
        assertNotEquals(old.id(), scoped.id());
        assertEquals("veh_one", scoped.vehicleId());
        var out = new ByteArrayOutputStream();
        LedgerCsv.write(out, List.of(old, scoped));
        assertEquals(List.of(old, scoped), read(out.toString(StandardCharsets.UTF_8), Set.of()).entries());
        assertEquals(1, read(header + ",座驾编号\n" + row + ",=1+1", Set.of()).issues().size());
        assertEquals("vehicle_id IS NULL", new LedgerStore.Scope("").where(null));
        assertEquals("x", new LedgerStore.Scope(null).where("x"));
        var one = new LedgerStore.Scope("veh_one");
        assertEquals("x AND vehicle_id = ?", one.where("x"));
        assertEquals(List.of("start", "end", "veh_one"), Arrays.asList(one.args("start", "end")));
    }

    @Test public void backupRoundTripsAllFieldsAndKeepsFormulaLikeNotesLiteral() throws Exception {
        LedgerEntry fuel = new LedgerEntry(UUID.randomUUID(), LocalDateTime.of(2026, 12, 9, 13, 39, 52),
                LedgerEntry.Category.FUEL, 12801, new BigDecimal("15.800"), BigDecimal.valueOf(42602), 200L,
                " =开头, \"中间\"\r\n第二行", true, true);
        LedgerEntry charge = new LedgerEntry(UUID.randomUUID(), LocalDateTime.of(2026, 12, 8, 0, 0),
                LedgerEntry.Category.CHARGE, 4260, new BigDecimal("30.125"), null, null, "'已复核", false, false);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        LedgerCsv.write(bytes, Arrays.asList(fuel, charge));
        String csv = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(csv.startsWith("\ufeff"));
        assertTrue(csv.contains("\"' =开头"));
        assertTrue(csv.contains("\"''已复核\""));
        LedgerCsv.Preview result = read(csv, new HashSet<>());
        assertEquals(Arrays.asList(fuel, charge), result.entries());
        assertTrue(result.issues().isEmpty());
    }

    @Test public void repeatedImportSkipsKnownIdsWhileKeepingTwoIdenticalSourceRows() throws Exception {
        String row = "2026/12/9 13:39,充电,42.60,28.400,车位 A\n";
        String csv = "日期时间,分类,实付金额,充电量（kWh）,备注\n" + row + row;
        var first = read(csv, new HashSet<>());
        assertEquals(2, first.entries().size());
        UUID firstId = first.entries().get(0).id();
        UUID secondId = first.entries().get(1).id();
        assertNotEquals(firstId, secondId);
        var repeated = read(csv, new HashSet<>(Arrays.asList(firstId, secondId)));
        assertEquals(2, repeated.duplicates());
        assertTrue(repeated.entries().isEmpty());
    }

    @Test public void explicitIdIsSkippedEvenIfLocalEntryWasEdited() throws Exception {
        UUID id = UUID.randomUUID();
        var result = read("记录编号,日期时间,实付金额,分类\n" + id + ",2026/12/09 13:39,10.35,停车\n",
                new HashSet<>(List.of(id)));
        assertEquals(1, result.duplicates());
        assertTrue(result.entries().isEmpty());
    }

    @Test public void invalidRowsAreReportedWithPhysicalLineNumbersAndValidRowsStillPreview() throws Exception {
        String csv = "\ufeff日期时间,实付金额 (¥),类别,备注\r\n"
                + "2026-12-09 13:39,42.60,充电,\"上半行\r\n下半行\"\r\n"
                + "2026-02-29 14:00,12.5,停车,\r\n"
                + "2026-12-09 13:39,1.001,洗车,\r\n"
                + "2026-12-09 13:39,12.15\r\n"
                + "2026-12-09 13:39,0,年检,\r\n";
        var result = read(csv, new HashSet<>());
        assertEquals(2, result.entries().size());
        assertEquals(4260L, result.entries().get(0).cents());
        assertEquals(0L, result.entries().get(1).cents());
        assertEquals(3, result.issues().size());
        assertEquals(4, result.issues().get(0).line());
        assertEquals(5, result.issues().get(1).line());
        assertEquals(6, result.issues().get(2).line());
    }

    @Test public void readsCommonFuelHeadersWithoutSubtractingTheDiscountAgain() throws Exception {
        var result = read("日期时间,加油量,实付金额,优惠立减,已加满,亮红灯\n2026/12/9 8:09,28,\"￥1,020.50\",23.50,是,否\n",
                new HashSet<>());
        LedgerEntry entry = result.entries().get(0);
        assertEquals(102050L, entry.cents());
        assertEquals(Long.valueOf(2350), entry.discountCents());
        assertEquals(LedgerEntry.Category.FUEL, entry.category());
        assertTrue(entry.fullTank());
    }

    @Test public void inconsistentCategoryAndRepeatedIdWithDifferentContentAreAnomalies() throws Exception {
        UUID id = UUID.randomUUID();
        String csv = "记录编号,日期时间,实付金额,分类,充电量\n" + id + ",2026-12-09 13:39,11,洗车,18\n"
                + id + ",2026-12-09 13:39,11,停车,\n" + id + ",2026-12-09 13:39,12,停车,\n";
        var result = read(csv, new HashSet<>());
        assertEquals(1, result.entries().size());
        assertEquals(2, result.issues().size());
        assertEquals(0, result.duplicates());
    }

    @Test public void corruptCsvHasNoPartialPreview() {
        assertThrows(IOException.class, () -> read("日期时间,实付金额\n2026-12-09 13:39,0\n\"未闭合", new HashSet<>()));
        assertThrows(IOException.class, () -> read("流水编号,余额\n1,3\n", new HashSet<>()));
    }

    private static LedgerCsv.Preview read(String text, Set<UUID> ids) throws Exception {
        return LedgerCsv.preview(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), ids);
    }
}
