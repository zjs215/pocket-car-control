package com.otrong.carcontrol.phone;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.Test;

/**
 * Regression guard preventing constructor-order NullPointerExceptions from
 * {@code ThemeStyles.bind(...)} synchronously invoking its callback before
 * referenced View/helper fields are initialized (as happened in phone-v0.10.5
 * with {@code PhoneCockpitCard.armHintStrip}).
 *
 * <p>Kept strictly Java 8 compatible so it runs cleanly under Android unit tests
 * without pulling in Robolectric.
 */
public final class ThemeStylesBindInitOrderTest {

    private static final Pattern THEME_BIND_PATTERN = Pattern.compile(
            "\\b(?:themeStyles\\(\\)|themeStyles|theme|styles)\\.bind\\s*\\(");

    private static final Pattern METHOD_CALL_PATTERN = Pattern.compile(
            "\\b([a-z][A-Za-z0-9_]*)\\s*\\(");

    private static final Set<String> IGNORED_CALL_TARGETS = new HashSet<String>(Arrays.asList(
            "if", "for", "while", "switch", "catch", "return", "new",
            "bind", "dp", "rounded", "squircle", "foreground", "surfaceColor",
            "panelStrokeColor", "isDayPalette", "paletteFor", "rippleFor",
            "glassChromeFill", "glassChromeStroke", "headerHairlineDividerColor",
            "headerCollapseFraction", "headerForegroundColor", "headerCapsuleFillColor",
            "headerCapsuleStrokeColor", "headerTitleScale", "shouldUseLightStatusBarIcons",
            "colors", "color", "categoryTint", "toneColor", "withAlpha",
            "applySystemBars", "formatRefreshCapsuleSpec", "resolveArmStripState",
            "resolveControlIconBitmaps", "effectiveLiftProgress", "computeLensBounds",
            "interpolateHeaderScrollY", "clampedCornerRadius", "invalidate"
    ));

    @Test
    public void themeStylesBindInvokesCallbackSynchronously() throws IOException {
        Path themeStylesPath = resolveExistingFile(
                "../shared/src/main/java/com/otrong/carcontrol/appearance/ThemeStyles.java",
                "shared/src/main/java/com/otrong/carcontrol/appearance/ThemeStyles.java",
                "android/shared/src/main/java/com/otrong/carcontrol/appearance/ThemeStyles.java");
        String src = readUtf8(themeStylesPath);
        int bindIdx = src.indexOf("public void bind(View view, BiConsumer<View, Palette> update)");
        assertTrue("ThemeStyles.bind signature must exist", bindIdx >= 0);
        int endIdx = src.indexOf("}", bindIdx);
        assertTrue("ThemeStyles.bind body must close", endIdx > bindIdx);
        String body = src.substring(bindIdx, endIdx);
        assertTrue("Expected synchronous update.accept(view, palette) in ThemeStyles.bind",
                body.contains("update.accept(view, palette);"));
    }

    @Test
    public void allThemeStylesBindCallbacksInitializeOrGuardLateFields() throws IOException {
        Path phoneMainDir = resolveExistingDir(
                "src/main/java/com/otrong/carcontrol/phone",
                "app/src/main/java/com/otrong/carcontrol/phone",
                "android/app/src/main/java/com/otrong/carcontrol/phone");

        List<Path> javaFiles = new ArrayList<Path>();
        Stream<Path> walk = Files.list(phoneMainDir);
        try {
            walk.filter(p -> p.toString().endsWith(".java"))
                    .sorted()
                    .forEach(javaFiles::add);
        } finally {
            walk.close();
        }
        assertFalse("Expected Java sources in " + phoneMainDir, javaFiles.isEmpty());

        int totalBindCalls = 0;
        List<String> violations = new ArrayList<String>();

        for (Path file : javaFiles) {
            String src = readUtf8(file);
            Matcher matcher = THEME_BIND_PATTERN.matcher(src);
            String fileName = file.getFileName().toString();
            while (matcher.find()) {
                totalBindCalls++;
                int callStart = matcher.start();
                String callback = extractCallArguments(src, matcher.end() - 1);
                List<String> referencedMethods = extractSameClassMethodCalls(callback, src);

                for (String methodName : referencedMethods) {
                    String methodBody = extractMethodBody(src, methodName);
                    if (methodBody == null) {
                        continue;
                    }
                    checkDereferencedInstanceFields(
                            fileName, src, callStart, methodName, methodBody, violations);
                }
            }
        }

        assertTrue("Expected to scan at least 80 ThemeStyles.bind calls, found " + totalBindCalls,
                totalBindCalls >= 80);
        assertTrue("Found unguarded late-initialized fields reachable from ThemeStyles.bind:\n"
                + joinLines(violations), violations.isEmpty());
    }

    @Test
    public void coreViewsGuardOrInitializeKnownFieldsBeforeThemeBind() throws IOException {
        Path phoneMainDir = resolveExistingDir(
                "src/main/java/com/otrong/carcontrol/phone",
                "app/src/main/java/com/otrong/carcontrol/phone",
                "android/app/src/main/java/com/otrong/carcontrol/phone");

        // 1. PhoneCockpitCard: armHintStrip is initialized after refreshCapsuleView bind -> must be null-guarded
        String cockpit = readUtf8(phoneMainDir.resolve("PhoneCockpitCard.java"));
        int syncArmIdx = cockpit.indexOf("private void syncArmStripVisuals()");
        assertTrue("PhoneCockpitCard.syncArmStripVisuals must exist", syncArmIdx >= 0);
        int armStripUse = cockpit.indexOf("armHintStrip.setVisibility", syncArmIdx);
        assertTrue("PhoneCockpitCard.syncArmStripVisuals must reference armHintStrip", armStripUse > syncArmIdx);
        assertTrue("armHintStrip must be null-guarded in syncArmStripVisuals()",
                cockpit.substring(syncArmIdx, armStripUse).contains("if (armHintStrip == null) return;"));

        // 2. MainActivity: vehicleHeaderDivider is initialized after vehicleHeader bind -> must be null-guarded
        String mainActivity = readUtf8(phoneMainDir.resolve("MainActivity.java"));
        int scrollIdx = mainActivity.indexOf("private void syncMiuixHeaderScroll()");
        assertTrue("MainActivity.syncMiuixHeaderScroll must exist", scrollIdx >= 0);
        int dividerUse = mainActivity.indexOf("vehicleHeaderDivider.setAlpha", scrollIdx);
        assertTrue("MainActivity.syncMiuixHeaderScroll must reference vehicleHeaderDivider", dividerUse > scrollIdx);
        assertTrue("vehicleHeaderDivider must be null-guarded in syncMiuixHeaderScroll()",
                mainActivity.substring(scrollIdx, dividerUse).contains("if (vehicleHeaderDivider != null)"));

        // 3. MiuixNavigationBar: all views used in bind callback initialized before bind
        String navBar = readUtf8(phoneMainDir.resolve("MiuixNavigationBar.java"));
        int navBind = navBar.indexOf("ui.themeStyles().bind(this,");
        assertTrue("MiuixNavigationBar bind must exist", navBind >= 0);
        assertAssignedBefore(navBar, navBind, "MiuixNavigationBar",
                Arrays.asList("backdropBlurView", "chromeOverlayView", "barContentView", "liquidGlassLensView"));

        // 4. LedgerEditor: all hero pod & slot views initialized before bind
        String ledgerEditor = readUtf8(phoneMainDir.resolve("LedgerEditor.java"));
        int editorBind = ledgerEditor.indexOf("ui.theme.bind(amountPod,");
        assertTrue("LedgerEditor bind must exist", editorBind >= 0);
        assertAssignedBefore(ledgerEditor, editorBind, "LedgerEditor",
                Arrays.asList("amountPod", "amountView", "amountSlotCard", "amountSlotLabel",
                        "amountSlotValue", "quantitySlotCard", "quantitySlotLabel",
                        "quantitySlotValue", "discountSlotCard", "discountSlotLabel",
                        "discountSlotValue", "unitPriceBadge"));

        // 5. LedgerScreen & BrandCenterUi: header views initialized before bind
        String ledgerScreen = readUtf8(phoneMainDir.resolve("LedgerScreen.java"));
        int ledgerBind = ledgerScreen.indexOf("styles.bind(headerGlassHost,");
        assertTrue("LedgerScreen bind must exist", ledgerBind >= 0);
        assertAssignedBefore(ledgerScreen, ledgerBind, "LedgerScreen",
                Arrays.asList("topBlurView", "topChromeOverlay", "headerDivider", "pageTitleView"));

        String brandCenter = readUtf8(phoneMainDir.resolve("BrandCenterUi.java"));
        int brandBind = brandCenter.indexOf("theme.bind(headerGlassHost,");
        assertTrue("BrandCenterUi bind must exist", brandBind >= 0);
        assertAssignedBefore(brandCenter, brandBind, "BrandCenterUi",
                Arrays.asList("topBlurView", "topChromeOverlay", "headerDivider", "pageTitle"));
    }

    private static void assertAssignedBefore(String src, int bindIndex, String owner, List<String> fields) {
        for (String field : fields) {
            Pattern assign = Pattern.compile("\\b" + Pattern.quote(field) + "\\s*=\\s*[^=]");
            Matcher m = assign.matcher(src);
            boolean foundBefore = false;
            while (m.find()) {
                if (m.start() < bindIndex) {
                    foundBefore = true;
                    break;
                }
            }
            assertTrue(owner + "." + field + " must be assigned before ThemeStyles.bind()", foundBefore);
        }
    }

    private static void checkDereferencedInstanceFields(
            String fileName,
            String src,
            int bindCallStart,
            String methodName,
            String methodBody,
            List<String> violations) {
        Pattern deref = Pattern.compile("\\b([a-z][A-Za-z0-9_]*View|[a-z][A-Za-z0-9_]*Strip|[a-z][A-Za-z0-9_]*Drawable|[a-z][A-Za-z0-9_]*Pill|[a-z][A-Za-z0-9_]*Divider)\\s*\\.");
        Matcher m = deref.matcher(methodBody);
        Set<String> checked = new HashSet<String>();
        while (m.find()) {
            String field = m.group(1);
            if (!checked.add(field)) {
                continue;
            }
            // Only care if declared as an instance field in this file (not a local/parameter)
            if (!isFieldDeclared(src, field)) {
                continue;
            }
            // Skip if null-guarded in the method before its first dereference
            int firstUse = m.start();
            String prefix = methodBody.substring(0, firstUse);
            if (prefix.contains(field + " == null") || prefix.contains(field + " != null")) {
                continue;
            }
            // Must be assigned in field initializer or strictly before bind() call
            if (hasFieldInitializer(src, field) || isAssignedBefore(src, field, bindCallStart)) {
                continue;
            }
            violations.add(fileName + ": bind() -> " + methodName + "() dereferences " + field
                    + " without prior initialization or null guard");
        }
    }

    private static boolean isFieldDeclared(String src, String field) {
        Pattern p = Pattern.compile("(?m)^\\s*(?:private|protected|public)?\\s*(?:final\\s+)?[A-Za-z0-9_<>.\\[\\]]+\\s+"
                + Pattern.quote(field) + "\\s*[;=]");
        return p.matcher(src).find();
    }

    private static boolean hasFieldInitializer(String src, String field) {
        Pattern p = Pattern.compile("(?m)^\\s*(?:private|protected|public)?\\s*(?:final\\s+)?[A-Za-z0-9_<>.\\[\\]]+\\s+"
                + Pattern.quote(field) + "\\s*=\\s*[^=]");
        return p.matcher(src).find();
    }

    private static boolean isAssignedBefore(String src, String field, int bindCallStart) {
        Pattern p = Pattern.compile("\\b" + Pattern.quote(field) + "\\s*=\\s*[^=]");
        Matcher m = p.matcher(src);
        while (m.find()) {
            if (m.start() < bindCallStart) {
                return true;
            }
        }
        return false;
    }

    private static String extractCallArguments(String src, int openParenIdx) {
        if (openParenIdx < 0 || openParenIdx >= src.length() || src.charAt(openParenIdx) != '(') {
            return "";
        }
        int depth = 0;
        for (int i = openParenIdx; i < src.length(); i++) {
            char c = src.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') {
                depth--;
                if (depth == 0) {
                    return src.substring(openParenIdx, i + 1);
                }
            }
        }
        return "";
    }

    private static List<String> extractSameClassMethodCalls(String snippet, String fullSrc) {
        List<String> names = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        Matcher m = METHOD_CALL_PATTERN.matcher(snippet);
        while (m.find()) {
            String name = m.group(1);
            if (IGNORED_CALL_TARGETS.contains(name) || !seen.add(name)) {
                continue;
            }
            if (m.start() > 0 && snippet.charAt(m.start() - 1) == '.') {
                continue;
            }
            if (extractMethodBody(fullSrc, name) != null) {
                names.add(name);
            }
        }
        return names;
    }

    private static String extractMethodBody(String src, String methodName) {
        Pattern p = Pattern.compile(
                "(?m)^\\s*(?:private|protected|public)?\\s*(?:static\\s+)?(?:final\\s+)?[A-Za-z0-9_<>.\\[\\]]+\\s+"
                        + Pattern.quote(methodName) + "\\s*\\([^)]*\\)\\s*\\{");
        Matcher m = p.matcher(src);
        if (!m.find()) {
            return null;
        }
        int braceStart = m.end() - 1;
        int depth = 0;
        for (int i = braceStart; i < src.length(); i++) {
            char c = src.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return src.substring(braceStart, i + 1);
                }
            }
        }
        return null;
    }

    private static Path resolveExistingFile(String... candidates) {
        for (String c : candidates) {
            Path p = Paths.get(c);
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        throw new AssertionError("None of the candidate files exist: " + Arrays.toString(candidates));
    }

    private static Path resolveExistingDir(String... candidates) {
        for (String c : candidates) {
            Path p = Paths.get(c);
            if (Files.isDirectory(p)) {
                return p;
            }
        }
        throw new AssertionError("None of the candidate directories exist: " + Arrays.toString(candidates));
    }

    private static String readUtf8(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static String joinLines(List<String> lines) {
        if (lines.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            sb.append(" - ").append(line).append('\n');
        }
        return sb.toString();
    }
}
