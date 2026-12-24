package com.otrong.carcontrol.phone;

import android.content.pm.PackageManager;

import com.otrong.carcontrol.appearance.LauncherIcons;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class LauncherIconsTest {
    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    @Test public void phoneLauncherOptionsIncludeBothTwoWheelIconsWhileWatchDefaultsKeepFour() {
        List<LauncherIcons.Option> phone = SettingsPageController.phoneLauncherIconOptions();
        assertEquals(6, phone.size());
        assertEquals(List.of("紫色软胶", "紫色两轮", "薄荷两轮", "黑白几何", "红色复古", "钴蓝折角"),
                phone.stream().map(LauncherIcons.Option::title).toList());
        assertEquals(List.of(
                SettingsPageController.DEFAULT_LAUNCHER_ALIAS,
                LauncherIcons.ALIAS_SCOOTER_PURPLE,
                LauncherIcons.ALIAS_SCOOTER_MINT,
                LauncherIcons.ALIAS_MONO,
                LauncherIcons.ALIAS_CORAL,
                LauncherIcons.ALIAS_COBALT
        ), phone.stream().map(LauncherIcons.Option::aliasName).toList());
        assertEquals(R.mipmap.ic_launcher_scooter_purple, phone.get(1).iconRes());
        assertEquals(R.mipmap.ic_launcher_scooter_mint, phone.get(2).iconRes());

        List<LauncherIcons.Option> watch = LauncherIcons.defaultOptions(
                "com.garage.watchcontrol.WatchActivity", 1, 2, 3, 4);
        assertEquals(4, watch.size());
        assertEquals(List.of("紫色软胶", "黑白几何", "红色复古", "钴蓝折角"),
                watch.stream().map(LauncherIcons.Option::title).toList());
    }

    @Test public void resolveSelectedIndexAndTitleTrackEnabledTwoWheelAndLegacyAliases() {
        List<LauncherIcons.Option> phone = SettingsPageController.phoneLauncherIconOptions();
        assertEquals(0, LauncherIcons.resolveSelectedIndex(phone, i -> PackageManager.COMPONENT_ENABLED_STATE_DEFAULT));
        assertEquals("紫色软胶", LauncherIcons.resolveCurrentTitle(phone, i -> PackageManager.COMPONENT_ENABLED_STATE_DEFAULT));

        assertEquals(1, LauncherIcons.resolveSelectedIndex(phone,
                i -> i == 1 ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED));
        assertEquals("紫色两轮", LauncherIcons.resolveCurrentTitle(phone,
                i -> i == 1 ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED));

        assertEquals(2, LauncherIcons.resolveSelectedIndex(phone,
                i -> i == 2 ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED));
        assertEquals("薄荷两轮", LauncherIcons.resolveCurrentTitle(phone,
                i -> i == 2 ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED));

        assertEquals(4, LauncherIcons.resolveSelectedIndex(phone,
                i -> i == 4 ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED));
        assertEquals("红色复古", LauncherIcons.resolveCurrentTitle(phone,
                i -> i == 4 ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED));
    }

    @Test public void phoneManifestDeclaresDisabledTwoWheelAliasesAndWatchManifestStaysUntouched() throws Exception {
        File appDir = resolveModuleDir("app");
        File watchDir = resolveModuleDir("watch");

        List<Element> phoneAliases = parseActivityAliases(new File(appDir, "src/main/AndroidManifest.xml"));
        Element scooterPurple = findAlias(phoneAliases, LauncherIcons.ALIAS_SCOOTER_PURPLE);
        Element scooterMint = findAlias(phoneAliases, LauncherIcons.ALIAS_SCOOTER_MINT);

        assertEquals("false", scooterPurple.getAttributeNS(ANDROID_NS, "enabled"));
        assertEquals("true", scooterPurple.getAttributeNS(ANDROID_NS, "exported"));
        assertEquals(".MainActivity", scooterPurple.getAttributeNS(ANDROID_NS, "targetActivity"));
        assertEquals("@mipmap/ic_launcher_scooter_purple", scooterPurple.getAttributeNS(ANDROID_NS, "icon"));
        assertEquals("@mipmap/ic_launcher_scooter_purple", scooterPurple.getAttributeNS(ANDROID_NS, "roundIcon"));

        assertEquals("false", scooterMint.getAttributeNS(ANDROID_NS, "enabled"));
        assertEquals("true", scooterMint.getAttributeNS(ANDROID_NS, "exported"));
        assertEquals(".MainActivity", scooterMint.getAttributeNS(ANDROID_NS, "targetActivity"));
        assertEquals("@mipmap/ic_launcher_scooter_mint", scooterMint.getAttributeNS(ANDROID_NS, "icon"));
        assertEquals("@mipmap/ic_launcher_scooter_mint", scooterMint.getAttributeNS(ANDROID_NS, "roundIcon"));

        assertTrue(new File(appDir, "src/main/res/drawable-nodpi/ic_launcher_art_scooter_purple.png").isFile());
        assertTrue(new File(appDir, "src/main/res/drawable-nodpi/ic_launcher_art_scooter_mint.png").isFile());
        assertTrue(new File(appDir, "src/main/res/mipmap-anydpi-v26/ic_launcher_scooter_purple.xml").isFile());
        assertTrue(new File(appDir, "src/main/res/mipmap-anydpi-v26/ic_launcher_scooter_mint.xml").isFile());

        String watchManifest = new String(
                Files.readAllBytes(new File(watchDir, "src/main/AndroidManifest.xml").toPath()),
                StandardCharsets.UTF_8);
        assertFalse(watchManifest.contains("LauncherIconScooter"));
    }

    private static File resolveModuleDir(String moduleName) {
        File cwd = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        if (cwd.getName().equals(moduleName) && new File(cwd, "src/main/AndroidManifest.xml").isFile()) {
            return cwd;
        }
        File sibling = new File(cwd.getParentFile(), moduleName);
        if (new File(sibling, "src/main/AndroidManifest.xml").isFile()) {
            return sibling;
        }
        File fromAndroidRoot = new File(cwd, moduleName);
        if (new File(fromAndroidRoot, "src/main/AndroidManifest.xml").isFile()) {
            return fromAndroidRoot;
        }
        return new File(cwd, "android/" + moduleName);
    }

    private static List<Element> parseActivityAliases(File manifestFile) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document doc = factory.newDocumentBuilder().parse(manifestFile);
        NodeList nodes = doc.getElementsByTagName("activity-alias");
        List<Element> list = new ArrayList<>(nodes.getLength());
        for (int i = 0; i < nodes.getLength(); i++) {
            list.add((Element) nodes.item(i));
        }
        return list;
    }

    private static Element findAlias(List<Element> aliases, String name) {
        return aliases.stream()
                .filter(el -> name.equals(el.getAttributeNS(ANDROID_NS, "name")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing activity-alias: " + name));
    }
}
