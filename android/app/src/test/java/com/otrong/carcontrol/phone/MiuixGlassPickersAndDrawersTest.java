package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class MiuixGlassPickersAndDrawersTest {

    @Test
    public void timeWheelNormalizesWrapAroundAndFormats24HourClock() {
        assertEquals(0, MiuixDateTimeSheet.clampMinuteOfDay(0));
        assertEquals(1439, MiuixDateTimeSheet.clampMinuteOfDay(-1));
        assertEquals(1425, MiuixDateTimeSheet.clampMinuteOfDay(-15));
        assertEquals(15, MiuixDateTimeSheet.clampMinuteOfDay(1455));

        assertEquals("00:00", MiuixDateTimeSheet.formatMinuteOfDay(0));
        assertEquals("07:30", MiuixDateTimeSheet.formatMinuteOfDay(450));
        assertEquals("23:45", MiuixDateTimeSheet.formatMinuteOfDay(-15));
    }

    @Test
    public void dateWheelClampsLeapYearsAndShortMonthsAccurately() {
        assertEquals(29, MiuixDateTimeSheet.maxDaysInMonth(2024, 2));
        assertEquals(28, MiuixDateTimeSheet.maxDaysInMonth(2026, 2));
        assertEquals(30, MiuixDateTimeSheet.maxDaysInMonth(2026, 4));
        assertEquals(31, MiuixDateTimeSheet.maxDaysInMonth(2026, 12));

        assertEquals(28, MiuixDateTimeSheet.clampDayOfMonth(2026, 2, 31));
        assertEquals(29, MiuixDateTimeSheet.clampDayOfMonth(2024, 2, 30));
        assertEquals(30, MiuixDateTimeSheet.clampDayOfMonth(2026, 11, 31));
        assertEquals(1, MiuixDateTimeSheet.clampDayOfMonth(2026, 5, 0));

        assertEquals(23, MiuixDateTimeSheet.wrapWheelIndex(-1, 24));
        assertEquals(0, MiuixDateTimeSheet.wrapWheelIndex(24, 24));
        assertEquals(0, MiuixDateTimeSheet.clampWheelIndex(-4, 12));
        assertEquals(11, MiuixDateTimeSheet.clampWheelIndex(19, 12));
    }

    @Test
    public void drawerInnerTilesUseTranslucentFrostedFillsAndSpecularRimWhenGlassActive() {
        int dayGlass = MiuixDateTimeSheet.resolveDrawerInnerTileFill(true, true, 0xFFEFF2F7);
        int nightGlass = MiuixDateTimeSheet.resolveDrawerInnerTileFill(false, true, 0xFF222E47);
        int daySolid = MiuixDateTimeSheet.resolveDrawerInnerTileFill(true, false, 0xFFEFF2F7);
        int nightSolid = MiuixDateTimeSheet.resolveDrawerInnerTileFill(false, false, 0xFF222E47);

        assertTrue(((dayGlass >>> 24) & 0xFF) < 200);
        assertTrue(((nightGlass >>> 24) & 0xFF) < 160);
        assertEquals(255, (daySolid >>> 24) & 0xFF);
        assertEquals(255, (nightSolid >>> 24) & 0xFF);

        assertEquals(MiuixUiPrimitives.LIGHT_GLASS_STROKE,
                MiuixDateTimeSheet.resolveDrawerInnerTileStroke(true, true, false, 0xFF256FF0, 0xFFDCE2EC));
        assertEquals(MiuixUiPrimitives.NIGHT_GLASS_STROKE,
                MiuixDateTimeSheet.resolveDrawerInnerTileStroke(false, true, false, 0xFF599CFF, 0xFF303C54));
        assertEquals(0xFF599CFF,
                MiuixDateTimeSheet.resolveDrawerInnerTileStroke(false, true, true, 0xFF599CFF, 0xFF303C54));
        assertEquals(0xFF303C54,
                MiuixDateTimeSheet.resolveDrawerInnerTileStroke(false, false, false, 0xFF599CFF, 0xFF303C54));
    }

    @Test
    public void phoneLedgerAndUnlockProfilesNoLongerInvokeLegacySystemDateOrTimePickerDialogs() throws Exception {
        Path ledgerPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/LedgerEditor.java",
                "src/main/java/com/otrong/carcontrol/phone/LedgerEditor.java");
        Path profilePath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/GalaxyUnlockProfileDialogs.java",
                "src/main/java/com/otrong/carcontrol/phone/GalaxyUnlockProfileDialogs.java");

        String ledgerSrc = new String(Files.readAllBytes(ledgerPath), StandardCharsets.UTF_8);
        String profileSrc = new String(Files.readAllBytes(profilePath), StandardCharsets.UTF_8);

        assertFalse(ledgerSrc.contains("DatePickerDialog"));
        assertFalse(ledgerSrc.contains("TimePickerDialog"));
        assertTrue(ledgerSrc.contains("MiuixDateTimeSheet.showDateTimePicker"));

        assertFalse(profileSrc.contains("TimePickerDialog"));
        assertTrue(profileSrc.contains("MiuixDateTimeSheet.showTimePicker"));
    }

    private static Path resolveProjectFile(String fromRepoRoot, String fromModuleDir) {
        Path p1 = Paths.get(fromModuleDir);
        if (Files.isRegularFile(p1)) return p1;
        Path p2 = Paths.get("app", fromModuleDir);
        if (Files.isRegularFile(p2)) return p2;
        return Paths.get("..", fromRepoRoot);
    }
}
