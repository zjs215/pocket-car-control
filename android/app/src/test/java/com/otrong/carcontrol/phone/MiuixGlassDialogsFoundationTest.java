package com.otrong.carcontrol.phone;

import android.view.View;
import android.view.ViewGroup;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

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

        assertTrue(ThemeDialogs.shouldInjectHandleOnlyHeader(true, false, false));
        assertFalse("Custom view with embedded leading drag handle must suppress duplicate header handle",
                ThemeDialogs.shouldInjectHandleOnlyHeader(true, false, true));
        assertFalse(ThemeDialogs.shouldInjectHandleOnlyHeader(true, true, false));
        assertFalse(ThemeDialogs.shouldInjectHandleOnlyHeader(false, false, false));
    }

    @Test
    public void blankOrNullTitlesDoNotCountAsVisibleTitleAndEmbeddedHandleHeuristicsStayExact() {
        assertFalse(ThemeDialogs.hasVisibleTitle(null));
        assertFalse(ThemeDialogs.hasVisibleTitle(""));
        assertFalse(ThemeDialogs.hasVisibleTitle("   \t\n "));
        assertTrue(ThemeDialogs.hasVisibleTitle("我的车库"));
        assertTrue(ThemeDialogs.hasVisibleTitle(" 添加爱车 "));

        float density = 3.0f;
        assertTrue("38dp x 4dp decorative pill is an embedded drag handle",
                ThemeDialogs.isEmbeddedDragHandleCandidate(true, Math.round(38 * density), Math.round(4 * density), density));
        assertTrue("40dp x 4.5dp decorative pill is an embedded drag handle",
                ThemeDialogs.isEmbeddedDragHandleCandidate(true, Math.round(40 * density), Math.round(4.5f * density), density));
        assertFalse("Accessible interactive control is never treated as a decorative drag handle",
                ThemeDialogs.isEmbeddedDragHandleCandidate(false, Math.round(38 * density), Math.round(4 * density), density));
        assertFalse("MATCH_PARENT divider is never treated as a drag handle",
                ThemeDialogs.isEmbeddedDragHandleCandidate(true, ViewGroup.LayoutParams.MATCH_PARENT, Math.round(1 * density), density));
        assertFalse("44dp x 44dp brand avatar is never treated as a drag handle",
                ThemeDialogs.isEmbeddedDragHandleCandidate(true, Math.round(44 * density), Math.round(44 * density), density));
    }

    @Test
    public void garageBottomSheetAndAllThemeDialogCustomViewsNeverEmbedDuplicateDragHandle() throws Exception {
        assertEquals(4, VehicleGarageController.GARAGE_SHEET_TOP_PADDING_DP);

        Path garagePath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/VehicleGarageController.java",
                "src/main/java/com/otrong/carcontrol/phone/VehicleGarageController.java");
        String garageSource = new String(Files.readAllBytes(garagePath), StandardCharsets.UTF_8);

        int methodStart = garageSource.indexOf("void showGarageManagerDialog()");
        int methodEnd = garageSource.indexOf("private View buildVehicleRowCard(", methodStart);
        assertTrue("showGarageManagerDialog must exist in VehicleGarageController", methodStart >= 0 && methodEnd > methodStart);
        String garageSheetBody = garageSource.substring(methodStart, methodEnd);

        assertFalse("showGarageManagerDialog must rely on ThemeDialogs handle injection without inner 38x4dp handle",
                garageSheetBody.contains("dp(38)") || garageSheetBody.contains("rounded(day ?"));
        assertTrue("showGarageManagerDialog must apply tightened top padding constant",
                garageSheetBody.contains("GARAGE_SHEET_TOP_PADDING_DP"));

        Path appSrcDir = resolveProjectDir("android/app/src/main/java", "src/main/java");
        Path sharedSrcDir = resolveProjectDir("android/shared/src/main/java", "../shared/src/main/java");
        Pattern inlinePillHandlePattern = Pattern.compile(
                "LayoutParams\\(\\s*(?:\\w+\\.)?dp\\(\\s*(?:3[2-9]|4[0-8])\\s*\\)\\s*,\\s*(?:\\w+\\.)?dp\\(\\s*[3-6](?:\\.5f)?\\s*\\)\\s*\\)");

        List<String> offendingFiles = new ArrayList<>();
        for (Path dir : List.of(appSrcDir, sharedSrcDir)) {
            try (Stream<Path> walk = Files.walk(dir)) {
                walk.filter(p -> p.toString().endsWith(".java")).forEach(file -> {
                    String name = file.getFileName().toString();
                    if ("ThemeDialogs.java".equals(name)) {
                        return;
                    }
                    try {
                        String src = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
                        if ("LedgerUi.java".equals(name)) {
                            // LedgerUi.dragHandleArea is exclusively for raw android.app.Dialog sheets (LedgerEditor / Receipt).
                            if (src.contains("dialogs.builder().setView")) {
                                offendingFiles.add(name + " (mixed dragHandleArea with ThemeDialogs.builder)");
                            }
                            return;
                        }
                        if (inlinePillHandlePattern.matcher(src).find()) {
                            offendingFiles.add(name + " (inline 32..48x3..6dp drag handle pill)");
                        }
                        if (src.contains("dragHandleArea(") && src.contains(".setView(")) {
                            // Ensure any caller of dragHandleArea uses raw Dialog rather than ThemeDialogs.builder().setView(...)
                            if (src.contains("dialogs.builder()\n                .setView")
                                    || src.contains("dialogs.builder().setView")
                                    || src.contains("dialogBuilder().setView")
                                    || src.contains("dialogBuilder()\n                .setView")) {
                                offendingFiles.add(name + " (passed dragHandleArea sheet into ThemeDialogs.builder)");
                            }
                        }
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                });
            }
        }
        assertTrue("No custom ThemeDialogs bottom sheet may draw a duplicate inner drag handle: " + offendingFiles,
                offendingFiles.isEmpty());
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

    private static Path resolveProjectDir(String fromRepoRoot, String fromModuleDir) {
        Path p1 = Paths.get(fromModuleDir);
        if (Files.isDirectory(p1)) return p1;
        Path p2 = Paths.get("app", fromModuleDir);
        if (Files.isDirectory(p2)) return p2;
        return Paths.get("..", fromRepoRoot);
    }
}
