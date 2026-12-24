package com.otrong.carcontrol.phone;

import android.view.View;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class MiuixGlassDialogsFoundationTest {

    @Test
    public void translucentActivitiesUseMaterialGarageTranslucentThemeInsteadOfLegacyGingerbreadTheme() throws Exception {
        Path manifestPath = resolveProjectFile("android/app/src/main/AndroidManifest.xml", "src/main/AndroidManifest.xml");
        Path stylesPath = resolveProjectFile("android/app/src/main/res/values/styles.xml", "src/main/res/values/styles.xml");

        String manifest = new String(Files.readAllBytes(manifestPath), StandardCharsets.UTF_8);
        String styles = new String(Files.readAllBytes(stylesPath), StandardCharsets.UTF_8);

        assertFalse("Legacy non-Material Theme.Translucent.NoTitleBar must never be used",
                manifest.contains("Theme.Translucent.NoTitleBar"));
        assertTrue(manifest.contains("android:name=\".AutomationTriggerActivity\""));
        assertTrue(manifest.contains("android:name=\".LockscreenRelayActivity\""));
        assertTrue(manifest.contains("android:theme=\"@style/GarageTranslucentTheme\""));

        assertTrue(styles.contains("name=\"GarageTranslucentTheme\""));
        assertTrue(styles.contains("Theme.Material.NoActionBar"));
        assertTrue(styles.contains("android:windowIsTranslucent"));
    }

    @Test
    public void actionButtonStylingCoversConfiguredStepButtonsEvenWhileTemporarilyHidden() {
        assertTrue(ThemeDialogs.shouldStyleActionButton(View.VISIBLE, "确认执行"));
        assertTrue(ThemeDialogs.shouldStyleActionButton(View.GONE, "上一步"));
        assertTrue(ThemeDialogs.shouldStyleActionButton(View.INVISIBLE, "恢复默认"));
        assertFalse(ThemeDialogs.shouldStyleActionButton(View.GONE, ""));
        assertFalse(ThemeDialogs.shouldStyleActionButton(View.GONE, null));
    }

    @Test
    public void titlelessBottomSheetsInjectTopDragHandleOnlyWhenMiuixSheetModeEnabled() {
        assertTrue(ThemeDialogs.shouldInjectHandleOnlyHeader(true, false));
        assertFalse(ThemeDialogs.shouldInjectHandleOnlyHeader(true, true));
        assertFalse(ThemeDialogs.shouldInjectHandleOnlyHeader(false, false));
        assertFalse(ThemeDialogs.shouldInjectHandleOnlyHeader(false, true));
    }

    @Test
    public void frostedGlassListRowCapsulesProvideTranslucentTintsAndRefractiveStrokes() {
        int dayIdleGlass = ThemeDialogs.resolveListRowFill(true, false, true);
        int nightIdleGlass = ThemeDialogs.resolveListRowFill(false, false, true);
        int dayIdleSolid = ThemeDialogs.resolveListRowFill(true, false, false);
        int nightIdleSolid = ThemeDialogs.resolveListRowFill(false, false, false);

        assertTrue(((dayIdleGlass >>> 24) & 0xFF) < 200);
        assertTrue(((nightIdleGlass >>> 24) & 0xFF) < 160);
        assertEquals(255, (dayIdleSolid >>> 24) & 0xFF);
        assertEquals(255, (nightIdleSolid >>> 24) & 0xFF);

        int daySelectedGlass = ThemeDialogs.resolveListRowFill(true, true, true);
        int nightSelectedGlass = ThemeDialogs.resolveListRowFill(false, true, true);
        assertTrue(((daySelectedGlass >>> 24) & 0xFF) > 0 && ((daySelectedGlass >>> 24) & 0xFF) < 100);
        assertTrue(((nightSelectedGlass >>> 24) & 0xFF) > 0 && ((nightSelectedGlass >>> 24) & 0xFF) < 100);

        int dayGlassStroke = ThemeDialogs.resolveListRowStroke(true, false, true, MiuixUiPrimitives.HYPER_BLUE_DAY);
        int nightGlassStroke = ThemeDialogs.resolveListRowStroke(false, false, true, MiuixUiPrimitives.HYPER_BLUE_NIGHT_GLASS);
        assertEquals(0x00FFFFFF, dayGlassStroke & 0x00FFFFFF);
        assertEquals(0x00FFFFFF, nightGlassStroke & 0x00FFFFFF);
        assertEquals(0, ThemeDialogs.resolveListRowStroke(true, false, false, MiuixUiPrimitives.HYPER_BLUE_DAY));

        int selectedStroke = ThemeDialogs.resolveListRowStroke(false, true, true, MiuixUiPrimitives.HYPER_BLUE_NIGHT_GLASS);
        assertEquals(MiuixUiPrimitives.HYPER_BLUE_NIGHT_GLASS & 0x00FFFFFF, selectedStroke & 0x00FFFFFF);
        assertTrue(((selectedStroke >>> 24) & 0xFF) >= 0x60);
    }

    private static Path resolveProjectFile(String fromRepoRoot, String fromModuleDir) {
        Path p1 = Paths.get(fromModuleDir);
        if (Files.isRegularFile(p1)) return p1;
        Path p2 = Paths.get("app", fromModuleDir);
        if (Files.isRegularFile(p2)) return p2;
        return Paths.get("..", fromRepoRoot);
    }
}
