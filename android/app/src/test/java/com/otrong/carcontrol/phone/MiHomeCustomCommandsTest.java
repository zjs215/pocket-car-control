package com.otrong.carcontrol.phone;

import android.appwidget.AppWidgetManager;
import android.content.SharedPreferences;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static com.otrong.carcontrol.phone.MiHomeVoice.Command.CLIMATE;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.LOCK;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.TEST;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.UNLOCK;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class MiHomeCustomCommandsTest {

    @Test
    public void customVehiclePrefixIsolatesTwoSameBrandCarsInBothDirections() {
        MiHomeCustomCommands.Rules car1Default = MiHomeCustomCommands.Rules.DEFAULT;
        MiHomeCustomCommands.Rules car2Prefixed =
                MiHomeCustomCommands.Rules.DEFAULT.withPrefix("星舰7");

        VoiceIngress car1Ingress = new VoiceIngress(brand -> car1Default);
        VoiceIngress car2Ingress = new VoiceIngress(brand -> car2Prefixed);
        long now = 100_000L;

        // Notification 1: standard GALAXY_V1:UNLOCK (plus legacy GARAGE_V1:UNLOCK) -> only Car 1 triggers
        VoiceAdapter.Notice defaultNotice = new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "n1", now, "GALAXY_V1:UNLOCK", "GALAXY_V1:UNLOCK", "米家");
        VoiceIngress.Accepted acceptedOnCar1 =
                car1Ingress.receive(BrandConfig.GALAXY, defaultNotice, (s, b) -> true, now, 10L);
        assertNotNull(acceptedOnCar1);
        assertEquals(CarAction.LOCK, acceptedOnCar1.proposal().action());
        assertEquals(ControlDirection.UNLOCK, acceptedOnCar1.proposal().direction());
        assertEquals(ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL,
                ActionRouter.classifyVoice(acceptedOnCar1.proposal(), BrandConfig.GALAXY));

        assertNull("Prefixed Car 2 must ignore default GALAXY_V1:UNLOCK",
                car2Ingress.receive(BrandConfig.GALAXY, defaultNotice, (s, b) -> true, now, 10L));
        assertNull("Prefixed Car 2 must also ignore legacy GARAGE_V1:UNLOCK",
                car2Ingress.receive(BrandConfig.GALAXY,
                        new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "n1b", now, "GARAGE_V1:UNLOCK", null, "米家"),
                        (s, b) -> true, now, 11L));

        // Notification 2: 星舰7:UNLOCK -> only Car 2 triggers, Car 1 ignores
        VoiceAdapter.Notice car2Notice = new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "n2", now + 20L, "星舰7:UNLOCK", "星舰7:UNLOCK", "米家");
        assertNull("Default Car 1 must ignore Car 2's prefixed notification",
                car1Ingress.receive(BrandConfig.GALAXY, car2Notice, (s, b) -> true, now + 20L, 30L));

        VoiceIngress.Accepted acceptedOnCar2 =
                car2Ingress.receive(BrandConfig.GALAXY, car2Notice, (s, b) -> true, now + 20L, 30L);
        assertNotNull(acceptedOnCar2);
        assertEquals("GALAXY_V1", acceptedOnCar2.proposal().namespace());
        assertEquals(CarAction.LOCK, acceptedOnCar2.proposal().action());
        assertEquals(ControlDirection.UNLOCK, acceptedOnCar2.proposal().direction());
        assertEquals(ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL,
                ActionRouter.classifyVoice(acceptedOnCar2.proposal(), BrandConfig.GALAXY));

        // Prefixed TEST command also routes cleanly as VoiceRoute.TEST
        VoiceIngress.Accepted testOnCar2 = car2Ingress.receive(
                BrandConfig.GALAXY,
                new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "n3", now + 40L, "星舰7:TEST", null, "米家"),
                (s, b) -> true,
                now + 40L,
                50L);
        assertNotNull(testOnCar2);
        assertEquals(VoiceAdapter.Kind.TEST, testOnCar2.proposal().kind());
        assertEquals(ActionRouter.VoiceRoute.TEST,
                ActionRouter.classifyVoice(testOnCar2.proposal(), BrandConfig.GALAXY));
    }

    @Test
    public void singleCommandCustomPhraseMatchesExactFieldAndRejectsConflictsOrSubstrings() {
        MiHomeCustomCommands.Rules rules = MiHomeCustomCommands.Rules.DEFAULT
                .withPrefix("星舰7")
                .withCommandOverride(UNLOCK, "星舰7开门")
                .withCommandOverride(CLIMATE, "二号车开空调");

        // Exact phrase with normal Mi Home title matches UNLOCK
        MiHomeVoice.Match matched = MiHomeVoice.match(
                "GALAXY_V1", rules, "星舰7开门", "星舰7开门", "米家");
        assertNotNull(matched);
        assertEquals(UNLOCK, matched.command());
        assertEquals("正文", matched.field());

        // Overridden command no longer responds to either default or prefixed standard code
        assertNull(MiHomeVoice.match("GALAXY_V1", rules, "GALAXY_V1:UNLOCK", null, "米家"));
        assertNull(MiHomeVoice.match("GALAXY_V1", rules, "星舰7:UNLOCK", null, "米家"));

        // Non-overridden command still responds to custom prefix
        MiHomeVoice.Match lockMatch = MiHomeVoice.match(
                "GALAXY_V1", rules, "星舰7:LOCK", null, "米家");
        assertNotNull(lockMatch);
        assertEquals(LOCK, lockMatch.command());

        // Substring / extra prefix text is strictly rejected
        assertNull(MiHomeVoice.match("GALAXY_V1", rules, "执行 星舰7开门", null, "米家"));

        // Conflicting commands across notification fields are strictly rejected
        assertNull(MiHomeVoice.match("GALAXY_V1", rules, "星舰7开门", "二号车开空调", "米家"));
        assertNull(MiHomeVoice.match("GALAXY_V1", rules, "星舰7开门", "GALAXY_V1:LOCK", "米家"));
        assertNull(MiHomeVoice.match("GALAXY_V1", rules, "星舰7开门", "LYNKCO_V1:TEST", "米家"));
    }

    @Test
    public void validationBlocksBoilerplateForeignNamespacesLineBreaksAndDuplicates() {
        MiHomeCustomCommands.Rules base = MiHomeCustomCommands.Rules.DEFAULT;

        // Trailing colon auto-trimmed on prefix
        MiHomeCustomCommands.ValidationResult trailingColon =
                MiHomeCustomCommands.validatePrefix(BrandConfig.GALAXY, base, "  星舰7： ");
        assertTrue(trailingColon.valid());
        assertEquals("星舰7", trailingColon.normalized());

        // Own default namespace normalizes back to empty default
        assertEquals("", MiHomeCustomCommands.validatePrefix(BrandConfig.GALAXY, base, "GALAXY_V1").normalized());
        assertEquals("", MiHomeCustomCommands.validatePrefix(BrandConfig.GALAXY, base, "GARAGE_V1").normalized());

        // Foreign brand namespace or mid-string colon or newline rejected
        assertFalse(MiHomeCustomCommands.validatePrefix(BrandConfig.GALAXY, base, "LYNKCO_V1").valid());
        assertFalse(MiHomeCustomCommands.validatePrefix(BrandConfig.GALAXY, base, "BYD_EXTERNAL").valid());
        assertFalse(MiHomeCustomCommands.validatePrefix(BrandConfig.GALAXY, base, "A:B").valid());
        assertFalse(MiHomeCustomCommands.validatePrefix(BrandConfig.GALAXY, base, "星舰\n7").valid());

        // Boilerplate, 1-char, newline, and foreign prefix rejected on per-command override
        assertFalse(MiHomeCustomCommands.validateCommandOverride(BrandConfig.GALAXY, base, UNLOCK, "米家").valid());
        assertFalse(MiHomeCustomCommands.validateCommandOverride(BrandConfig.GALAXY, base, UNLOCK, "手机通知").valid());
        assertFalse(MiHomeCustomCommands.validateCommandOverride(BrandConfig.GALAXY, base, UNLOCK, "执行成功").valid());
        assertFalse(MiHomeCustomCommands.validateCommandOverride(BrandConfig.GALAXY, base, UNLOCK, "TEST").valid());
        assertFalse(MiHomeCustomCommands.validateCommandOverride(BrandConfig.GALAXY, base, UNLOCK, "解").valid());
        assertFalse(MiHomeCustomCommands.validateCommandOverride(BrandConfig.GALAXY, base, UNLOCK, "星舰7\n解锁").valid());
        assertFalse(MiHomeCustomCommands.validateCommandOverride(BrandConfig.GALAXY, base, UNLOCK, "LYNKCO_V1:LOCK_TOGGLE").valid());
        assertFalse(MiHomeCustomCommands.validateCommandOverride(BrandConfig.GALAXY, base, UNLOCK, "GALAXY_V1:LOCK").valid());

        // Duplicate override across two commands of the same brand rejected
        MiHomeCustomCommands.Rules withUnlock = base.withCommandOverride(UNLOCK, "星舰7解锁");
        assertFalse(MiHomeCustomCommands.validateCommandOverride(
                BrandConfig.GALAXY, withUnlock, LOCK, "星舰7解锁").valid());
        assertTrue(MiHomeCustomCommands.validateCommandOverride(
                BrandConfig.GALAXY, withUnlock, LOCK, "星舰7上锁").valid());
    }

    @Test
    public void persistsPerBrandIntegratesWithCommandListAndBrandProfileStore() {
        SharedPreferences prefs = new InMemoryPrefs().asSharedPreferences();
        MiHomeCustomCommands store = new MiHomeCustomCommands(prefs);

        assertFalse(MiHomeCustomCommands.hasSavedBrandConfig(prefs, "GALAXY"));

        MiHomeCustomCommands.Rules saved = MiHomeCustomCommands.Rules.DEFAULT
                .withPrefix("银河E5")
                .withCommandOverride(UNLOCK, "E5开门");
        store.save("GALAXY", saved);

        assertTrue(MiHomeCustomCommands.hasSavedBrandConfig(prefs, "GALAXY"));
        assertTrue(BrandProfileStore.hasSavedProfile(prefs, null, BrandConfig.GALAXY));
        assertEquals(saved, store.load("GALAXY"));
        assertEquals(MiHomeCustomCommands.Rules.DEFAULT, store.load("ZEEKR"));

        MiHomeCommandList.Snapshot snapshot = MiHomeCommandList.read(
                BrandConfig.GALAXY,
                AppWidgetManager.INVALID_APPWIDGET_ID,
                false,
                Set.of(),
                Map.of(),
                saved);
        MiHomeCommandList.Row unlockRow = snapshot.rows().stream()
                .filter(r -> r.command() == UNLOCK)
                .findFirst()
                .orElseThrow();
        assertEquals("E5开门", unlockRow.code());
        assertTrue(unlockRow.customized());
        assertTrue(unlockRow.toString().contains("已自定义"));

        MiHomeCommandList.Row testRow = snapshot.rows().stream()
                .filter(r -> r.command() == TEST)
                .findFirst()
                .orElseThrow();
        assertEquals("银河E5:TEST", testRow.code());
        assertTrue(testRow.customized());

        store.reset("GALAXY");
        assertFalse(MiHomeCustomCommands.hasSavedBrandConfig(prefs, "GALAXY"));
        assertEquals(MiHomeCustomCommands.Rules.DEFAULT, store.load("GALAXY"));
    }

    private static final class InMemoryPrefs {
        private final Map<String, Object> data = new HashMap<>();

        SharedPreferences asSharedPreferences() {
            SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                    SharedPreferences.Editor.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.Editor.class},
                    (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "putString", "putBoolean", "putInt", "putLong", "putFloat" -> {
                                if (args[1] == null) data.remove((String) args[0]);
                                else data.put((String) args[0], args[1]);
                                return proxy;
                            }
                            case "remove" -> {
                                data.remove((String) args[0]);
                                return proxy;
                            }
                            case "clear" -> {
                                data.clear();
                                return proxy;
                            }
                            case "commit" -> {
                                return true;
                            }
                            case "apply" -> {
                                return null;
                            }
                            default -> throw new UnsupportedOperationException(method.getName());
                        }
                    });
            return (SharedPreferences) Proxy.newProxyInstance(
                    SharedPreferences.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getAll" -> Map.copyOf(data);
                        case "contains" -> data.containsKey((String) args[0]);
                        case "getString" -> (String) data.getOrDefault((String) args[0], args[1]);
                        case "getBoolean" -> (Boolean) data.getOrDefault((String) args[0], args[1]);
                        case "getInt" -> (Integer) data.getOrDefault((String) args[0], args[1]);
                        case "getLong" -> (Long) data.getOrDefault((String) args[0], args[1]);
                        case "edit" -> editor;
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }
}
