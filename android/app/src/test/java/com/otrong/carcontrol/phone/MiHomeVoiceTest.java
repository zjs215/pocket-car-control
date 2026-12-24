package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.EnumSet;
import java.util.Map;

import static com.otrong.carcontrol.phone.MiHomeVoice.Command.CHARGE_PORT_CLOSE;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.CHARGE_PORT_OPEN;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.CLIMATE;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.CLIMATE_CLOSE;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.CLIMATE_OPEN;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.COOL;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.COOL_CLOSE;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.COOL_OPEN;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.DEFROST;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.DEFROST_CLOSE;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.DEFROST_OPEN;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.ENGINE;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.ENGINE_CLOSE;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.ENGINE_OPEN;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.FIND;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.HEAT;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.HEAT_CLOSE;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.HEAT_OPEN;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.LOCK;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.LOCK_TOGGLE;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.PURIFY;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.PURIFY_CLOSE;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.PURIFY_OPEN;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.SENTRY;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.SENTRY_CLOSE;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.SENTRY_OPEN;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.SUNROOF;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.SUNROOF_CLOSE;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.SUNROOF_OPEN;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.TEST;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.TRUNK_CLOSE;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.TRUNK_OPEN;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.TRUNK_TOGGLE;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.UNLOCK;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.WINDOW_CLOSE;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.WINDOW_OPEN;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.WINDOW_TOGGLE;
import static com.otrong.carcontrol.phone.MiHomeVoice.Command.WINDOW_VENT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class MiHomeVoiceTest {
    @Test public void namespacesAreIsolatedAndUnverifiedLynkControlsAreClosed() {
        assertEquals(TEST, MiHomeVoice.match("LYNKCO_V1", "LYNKCO_V1:TEST", null, null).command());
        assertNull(MiHomeVoice.match("LYNKCO_V1", "GARAGE_V1:TEST", null, null));
        assertNull(MiHomeVoice.match("GARAGE_V1", "LYNKCO_V1:TEST", null, null));
        for (MiHomeVoice.Command command : MiHomeVoice.Command.values()) {
            if (!MiHomeVoice.enabled("LYNKCO_V1", command)) {
                assertNull(MiHomeVoice.match("LYNKCO_V1", "LYNKCO_V1:" + command.name(), null, null));
            }
        }
    }

    @Test public void lynkListsSupportedCommandsPreservingTogglesAndAddingDirectionalSwitches() {
        assertEquals(36, MiHomeVoice.commands("LYNKCO_V1").length);
        for (MiHomeVoice.Command command : MiHomeVoice.commands("LYNKCO_V1")) {
            String code = "LYNKCO_V1:" + command.name();
            assertEquals(command, MiHomeVoice.match("LYNKCO_V1", code, null, null).command());
            VoiceAdapter.Proposal proposal = proposal(BrandConfig.LYNKCO, code);
            assertNotNull(proposal);
            assertNull(code, proposal.action());
            if (command == TEST) {
                assertEquals(VoiceAdapter.Kind.TEST, proposal.kind());
                assertNull(code, proposal.toggle());
            } else {
                assertEquals(VoiceAdapter.Kind.CONTROL, proposal.kind());
                LynkConfirmation expectedToggle = switch (command) {
                    case WINDOW_VENT -> LynkConfirmation.VENT;
                    case WINDOW_OPEN -> LynkConfirmation.OPEN;
                    case WINDOW_CLOSE -> LynkConfirmation.CLOSE;
                    default -> LynkConfirmation.valueOf(command.name());
                };
                assertEquals(code, expectedToggle, proposal.toggle());
                assertEquals(code, expectedToggle.requiredDirection(), proposal.direction());
            }
        }
        // Verify every toggle command is preserved alongside its new directional open/close or lock/unlock commands
        for (MiHomeVoice.Command preservedToggle : new MiHomeVoice.Command[]{
                LOCK_TOGGLE, WINDOW_TOGGLE, TRUNK_TOGGLE, CLIMATE, ENGINE,
                SUNROOF, HEAT, COOL, PURIFY, DEFROST, SENTRY, FIND}) {
            VoiceAdapter.Proposal p = proposal(BrandConfig.LYNKCO, "LYNKCO_V1:" + preservedToggle.name());
            assertNotNull(preservedToggle.name(), p);
            assertNull(preservedToggle.name(), p.direction());
            assertEquals("", p.directionBlock(ControlDirection.LOCK));
            assertEquals("", p.directionBlock(ControlDirection.UNLOCK));
            assertEquals("", p.directionBlock(ControlDirection.OPEN));
            assertEquals("", p.directionBlock(ControlDirection.CLOSE));
            assertEquals("", p.directionBlock(null));
        }
        Map<MiHomeVoice.Command, ControlDirection> directionalExpected = Map.ofEntries(
                Map.entry(LOCK, ControlDirection.LOCK),
                Map.entry(UNLOCK, ControlDirection.UNLOCK),
                Map.entry(WINDOW_OPEN, ControlDirection.OPEN),
                Map.entry(WINDOW_VENT, ControlDirection.OPEN),
                Map.entry(WINDOW_CLOSE, ControlDirection.CLOSE),
                Map.entry(TRUNK_OPEN, ControlDirection.OPEN),
                Map.entry(TRUNK_CLOSE, ControlDirection.CLOSE),
                Map.entry(CLIMATE_OPEN, ControlDirection.OPEN),
                Map.entry(CLIMATE_CLOSE, ControlDirection.CLOSE),
                Map.entry(ENGINE_OPEN, ControlDirection.OPEN),
                Map.entry(ENGINE_CLOSE, ControlDirection.CLOSE),
                Map.entry(SUNROOF_OPEN, ControlDirection.OPEN),
                Map.entry(SUNROOF_CLOSE, ControlDirection.CLOSE),
                Map.entry(HEAT_OPEN, ControlDirection.OPEN),
                Map.entry(HEAT_CLOSE, ControlDirection.CLOSE),
                Map.entry(COOL_OPEN, ControlDirection.OPEN),
                Map.entry(COOL_CLOSE, ControlDirection.CLOSE),
                Map.entry(PURIFY_OPEN, ControlDirection.OPEN),
                Map.entry(PURIFY_CLOSE, ControlDirection.CLOSE),
                Map.entry(DEFROST_OPEN, ControlDirection.OPEN),
                Map.entry(DEFROST_CLOSE, ControlDirection.CLOSE),
                Map.entry(SENTRY_OPEN, ControlDirection.OPEN),
                Map.entry(SENTRY_CLOSE, ControlDirection.CLOSE));
        directionalExpected.forEach((cmd, dir) -> {
            VoiceAdapter.Proposal p = proposal(BrandConfig.LYNKCO, "LYNKCO_V1:" + cmd.name());
            assertNotNull(cmd.name(), p);
            assertEquals(cmd.name(), dir, p.direction());
            assertEquals(cmd.name(), "", p.directionBlock(dir));
            ControlDirection opposite = dir == ControlDirection.LOCK ? ControlDirection.UNLOCK
                    : dir == ControlDirection.UNLOCK ? ControlDirection.LOCK
                    : dir == ControlDirection.OPEN ? ControlDirection.CLOSE : ControlDirection.OPEN;
            assertFalse(cmd.name(), p.directionBlock(opposite).isEmpty());
            assertFalse(cmd.name(), p.directionBlock(null).isEmpty());
        });

        // Charge port remains closed on Lynk voice
        for (MiHomeVoice.Command command : new MiHomeVoice.Command[]{CHARGE_PORT_OPEN, CHARGE_PORT_CLOSE}) {
            assertNull(MiHomeVoice.match("LYNKCO_V1", "LYNKCO_V1:" + command.name(), null, null));
        }
        assertNull(MiHomeVoice.match("UNKNOWN", "UNKNOWN:TEST", null, null));
        assertNull(MiHomeVoice.match("LYNKCO_V1", "LYNKCO_V1:LOCK", "LYNKCO_V1:TEST", null));
        assertNull(MiHomeVoice.match("LYNKCO_V1", "LYNKCO_V1:LOCK", "LYNKCO_V1:UNLOCK", null));
        assertTrue(MiHomeVoice.supported("HAJIRUI_EXTERNAL"));
        assertEquals(LOCK, MiHomeVoice.match("HAJIRUI_EXTERNAL", "HAJIRUI_EXTERNAL:LOCK", null, null).command());
        assertEquals(UNLOCK, MiHomeVoice.match("LINGSANFANG_EXTERNAL", "LINGSANFANG_EXTERNAL:UNLOCK", null, null).command());
        assertEquals(FIND, MiHomeVoice.match("LINGSANFANG_EXTERNAL", "LINGSANFANG_EXTERNAL:FIND", null, null).command());
        // Lynk-only extended directional commands remain isolated from generic external namespaces
        assertNull(MiHomeVoice.match("HAJIRUI_EXTERNAL", "HAJIRUI_EXTERNAL:SUNROOF_OPEN", null, null));
        assertNull(MiHomeVoice.match("GALAXY_V1", "GALAXY_V1:SENTRY_OPEN", null, null));
    }

    @Test public void acceptsOnlyTheOfficialPackage() {
        assertTrue(MiHomeVoice.isSource("com.xiaomi.smarthome"));
        assertFalse(MiHomeVoice.isSource("com.xiaomi.smarthome.other"));
        assertFalse(MiHomeVoice.isSource("米家"));
    }

    @Test public void everySupportedNonLynkCommandUsesItsOwnBrandAction() {
        for (BrandConfig brand : java.util.List.of(BrandConfig.GALAXY, BrandConfig.GEELY, BrandConfig.ZEEKR)) {
            for (MiHomeVoice.Command command : MiHomeVoice.commands(brand.namespace)) {
                String code = brand.namespace + ":" + command.name();
                VoiceAdapter.Proposal proposal = proposal(brand, code);
                assertNotNull(code, proposal);
                assertEquals(code, command.action, proposal.action());
                assertNull(code, proposal.toggle());
                assertEquals(code, command == TEST ? ActionRouter.VoiceRoute.TEST
                        : ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL, ActionRouter.classifyVoice(proposal, brand));
            }
        }
    }

    private static VoiceAdapter.Proposal proposal(BrandConfig brand, String code) {
        return new MiHomeVoice().parse(brand,
                new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, code, 60_000, code, null, null));
    }

    @Test public void recognizesExactCodesAndRejectsConflictingFields() {
        assertEquals(new MiHomeVoice.Match(TEST, "正文"),
                MiHomeVoice.match(new StringBuilder(TEST.code), TEST.code, "米家"));
        assertEquals(new MiHomeVoice.Match(FIND, "展开正文"),
                MiHomeVoice.match("米家", FIND.code, null));
        assertEquals(new MiHomeVoice.Match(FIND, "标题"),
                MiHomeVoice.match(null, null, FIND.code));
        assertEquals(CarAction.FIND, FIND.action);
        assertNull(TEST.action);
        assertNull(MiHomeVoice.match("手机通知 " + FIND.code, null, null));
        assertNull(MiHomeVoice.match("GARAGE_V1:UNKNOWN", null, null));
        assertNull(MiHomeVoice.match(TEST.code, null, FIND.code));
        assertNull(MiHomeVoice.match(TEST.code, "LYNKCO_V1:TEST", null));
    }

    @Test public void everyGalaxyActionHasAnExactVoiceCode() {
        EnumSet<CarAction> mapped = EnumSet.noneOf(CarAction.class);
        for (MiHomeVoice.Command command : MiHomeVoice.commands("GALAXY_V1")) {
            assertEquals(command, MiHomeVoice.match(command.code, null, null).command());
            if (command.action != null) mapped.add(command.action);
        }
        EnumSet<CarAction> galaxy = EnumSet.allOf(CarAction.class);
        galaxy.removeIf(action -> action == CarAction.CHARGE_PORT || action.id.startsWith("lynk_") || action.id.startsWith("li_")
                || action == CarAction.WINDOW_TOGGLE || action == CarAction.UNLOCK
                || action == CarAction.CLIMATE_TOGGLE
                || action == CarAction.ENGINE || action == CarAction.SUNROOF);
        assertEquals(galaxy, mapped);
        assertEquals(16, MiHomeVoice.commands("GALAXY_V1").length);
    }

    @Test public void oldAndNewGalaxyCodesShareOneAuthorizedNamespaceAndRepeatWindow() {
        String legacyFind = "GARAGE_V1:FIND";
        assertEquals(FIND, MiHomeVoice.match("GALAXY_V1", legacyFind, FIND.code, null).command());
        assertNull(MiHomeVoice.match("GALAXY_V1", legacyFind, "GALAXY_V1:LOCK", null));
        assertNull(MiHomeVoice.match("GEELY_V1", "GEELY_V1:FIND", legacyFind, null));
        assertNull(MiHomeVoice.match("LYNKCO_V1", FIND.code, "LYNKCO_V1:TEST", null));

        VoiceIngress ingress = new VoiceIngress();
        long now = 60_000;
        VoiceIngress.Accepted accepted = ingress.receive(BrandConfig.GALAXY,
                new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "legacy", now, legacyFind, null, null),
                (source, brand) -> true, now, 0);
        assertEquals("GALAXY_V1", accepted.proposal().namespace());
        assertEquals(CarAction.FIND, accepted.proposal().action());
        assertNull(accepted.proposal().toggle());
        assertNull(receive(ingress, "new-code", now + 1, now + 1, 1, FIND));
    }

    @Test public void lockAndUnlockOnlyUseTheCorrectButtonDirection() {
        assertEquals(CarAction.LOCK, LOCK.action);
        assertEquals(CarAction.LOCK, UNLOCK.action);
        assertEquals("", LOCK.directionBlock(ControlDirection.LOCK));
        assertEquals("", UNLOCK.directionBlock(ControlDirection.UNLOCK));
        assertFalse(LOCK.directionBlock(ControlDirection.UNLOCK).isEmpty());
        assertFalse(UNLOCK.directionBlock(ControlDirection.LOCK).isEmpty());
        assertFalse(UNLOCK.directionBlock(null).isEmpty());
    }

    @Test public void namedWindowOpeningCommandsNeverUseTheClosingDirection() {
        for (MiHomeVoice.Command command : new MiHomeVoice.Command[]{WINDOW_OPEN, WINDOW_VENT}) {
            assertEquals("", command.directionBlock(ControlDirection.OPEN));
            assertFalse(command.directionBlock(ControlDirection.CLOSE).isEmpty());
            assertFalse(command.directionBlock(null).isEmpty());
        }
    }

    @Test public void closeCommandMatchesOnlyClosingButtonsAcrossBrands() {
        for (String code : new String[]{"GALAXY_V1:WINDOW_CLOSE", "GARAGE_V1:WINDOW_CLOSE"}) {
            VoiceAdapter.Proposal close = proposal(BrandConfig.GALAXY, code);
            assertNotNull(close);
            assertEquals(ControlDirection.CLOSE, close.direction());
            assertEquals("", close.directionBlock(ControlDirection.CLOSE));
            assertFalse(close.directionBlock(ControlDirection.OPEN).isEmpty());
            assertFalse(close.directionBlock(null).isEmpty());
        }
        var closeGeely = proposal(BrandConfig.GEELY, "GEELY_V1:WINDOW_CLOSE");
        assertEquals(ControlDirection.CLOSE, closeGeely.direction());
        assertFalse(closeGeely.directionBlock(ControlDirection.OPEN).isEmpty());
        assertFalse(closeGeely.directionBlock(null).isEmpty());

        var closeLynk = proposal(BrandConfig.LYNKCO, "LYNKCO_V1:WINDOW_CLOSE");
        assertNotNull(closeLynk);
        assertEquals(LynkConfirmation.CLOSE, closeLynk.toggle());
        assertEquals(ControlDirection.CLOSE, closeLynk.direction());
        assertEquals("", closeLynk.directionBlock(ControlDirection.CLOSE));
        assertFalse(closeLynk.directionBlock(ControlDirection.OPEN).isEmpty());
        assertFalse(closeLynk.directionBlock(null).isEmpty());

        assertNull(proposal(BrandConfig.ZEEKR, "ZEEKR_V1:WINDOW_CLOSE"));
    }

    @Test public void toggleCommandsPreserveExplicitOpenCloseAndSupportBidirectionalSwitching() {
        for (String code : new String[]{"GALAXY_V1:LOCK_TOGGLE", "GARAGE_V1:LOCK_TOGGLE"}) {
            VoiceAdapter.Proposal lockToggle = proposal(BrandConfig.GALAXY, code);
            assertNotNull(code, lockToggle);
            assertEquals(CarAction.LOCK, lockToggle.action());
            assertNull(lockToggle.direction());
            assertNull(lockToggle.toggle());
            assertEquals("", lockToggle.directionBlock(ControlDirection.LOCK));
            assertEquals("", lockToggle.directionBlock(ControlDirection.UNLOCK));
        }
        VoiceAdapter.Proposal geelyLockToggle = proposal(BrandConfig.GEELY, "GEELY_V1:LOCK_TOGGLE");
        assertNotNull(geelyLockToggle);
        assertEquals(CarAction.LOCK, geelyLockToggle.action());
        assertNull(geelyLockToggle.direction());
        assertEquals("", geelyLockToggle.directionBlock(ControlDirection.LOCK));
        assertEquals("", geelyLockToggle.directionBlock(ControlDirection.UNLOCK));
        assertEquals(CarAction.WINDOW_OPEN, proposal(BrandConfig.GEELY, "GEELY_V1:WINDOW_TOGGLE").action());
        assertEquals(CarAction.TRUNK, proposal(BrandConfig.ZEEKR, "ZEEKR_V1:TRUNK_TOGGLE").action());
        assertNull(proposal(BrandConfig.GEELY, "GEELY_V1:TRUNK"));
        assertNull(proposal(BrandConfig.ZEEKR, "GEELY_V1:WINDOW_VENT"));
        assertEquals(CarAction.LOCK, proposal(BrandConfig.ZEEKR, "ZEEKR_V1:LOCK_TOGGLE").action());
        assertNull(proposal(BrandConfig.ZEEKR, "ZEEKR_V1:WINDOW_TOGGLE"));

        for (String code : new String[]{"GALAXY_V1:WINDOW_TOGGLE", "GARAGE_V1:WINDOW_TOGGLE"}) {
            VoiceAdapter.Proposal windowToggle = proposal(BrandConfig.GALAXY, code);
            assertNotNull(code, windowToggle);
            assertEquals(CarAction.WINDOW_OPEN, windowToggle.action());
            assertNull(windowToggle.direction());
            assertNull(windowToggle.toggle());
            assertEquals("", windowToggle.directionBlock(ControlDirection.OPEN));
            assertEquals("", windowToggle.directionBlock(ControlDirection.CLOSE));
        }

        VoiceIngress ingress = new VoiceIngress();
        long now = 60_000;
        assertNotNull(receive(ingress, "lock", now, now, 0, LOCK));
        assertNotNull(receive(ingress, "unlock", now + 1, now + 1, 1, UNLOCK));
        assertNotNull(receive(ingress, "lock-toggle", now + 2, now + 2, 2, LOCK_TOGGLE));
        assertNull(receive(ingress, "lock-toggle-repeat", now + 3, now + 3, 3, LOCK_TOGGLE));
        assertNotNull(receive(ingress, "window-toggle", now + 4, now + 4, 4, WINDOW_TOGGLE));
    }

    @Test public void closingAndOpeningHaveSeparateRepeatWindows() {
        for (MiHomeVoice.Command open : new MiHomeVoice.Command[]{WINDOW_VENT, WINDOW_OPEN}) {
            VoiceIngress ingress = new VoiceIngress();
            long now = 60_000;
            assertNotNull(receive(ingress, "open", now, now, 0, open));
            assertNotNull(receive(ingress, "close", now + 1, now + 1, 1, WINDOW_CLOSE));
            assertNull(receive(ingress, "repeat", now + 2, now + 2, 2, WINDOW_CLOSE));
        }
    }

    @Test public void onlyFreshPostsAreAccepted() {
        VoiceIngress voice = new VoiceIngress();
        long now = 60_000;
        assertNull(receive(voice, "old", now - VoiceIngress.MAX_AGE_MS - 1, now, 0, TEST));
        assertNull(receive(voice, "future", now + 1, now, 0, FIND));
        assertNotNull(receive(voice, "fresh", now - VoiceIngress.MAX_AGE_MS, now, 0, TEST));
    }

    @Test public void aRepeatedNotificationNeverStartsAnotherDispatchWithinItsLifetime() {
        VoiceIngress voice = new VoiceIngress();
        assertNotNull(receive(voice, "mi-home-alert", 60_000, 60_000, 100, FIND));
        assertNull(receive(voice, "mi-home-alert", 60_000, 75_000, 15_100, FIND));
        assertNotNull(receive(voice, "mi-home-alert", 75_000, 75_000, 15_100, FIND));
    }

    @Test public void repeatWindowOnlySuppressesTheSameCommand() {
        VoiceIngress voice = new VoiceIngress();
        long now = 60_000;
        assertNotNull(receive(voice, "first", now, now, 0, FIND));
        assertNull(receive(voice, "redelivery", now + 1, now + 1, 1, FIND));
        assertNotNull(receive(voice, "test", now + 1, now + 1, 1, TEST));
        assertNotNull(receive(voice, "other", now + 1, now + 1, 1, LOCK));
        long repeat = VoiceIngress.REPEAT_MS;
        assertNull(receive(voice, "redelivery", now + 1, now + repeat, repeat, FIND));
        assertNotNull(receive(voice, "new-find", now + repeat, now + repeat, repeat, FIND));
    }

    @Test public void anotherSourceOrBrandCannotSubmitMiHomeControl() {
        VoiceIngress ingress = new VoiceIngress();
        for (String source : new String[]{"com.xiaomi.smarthome.other", OppoVoiceAdapter.PACKAGE}) {
            assertNull(ingress.receive(BrandConfig.GALAXY,
                    new VoiceAdapter.Notice(source, "notice", 60_000, UNLOCK.code, null, null),
                    (entry, brand) -> true, 60_000, 0));
        }
        assertNull(ingress.receive(BrandConfig.GEELY,
                new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "notice", 60_000, UNLOCK.code, null, null),
                (entry, brand) -> true, 60_000, 0));
        VoiceIngress.Accepted accepted = receive(ingress, "notice", 60_000, 60_000, 0, UNLOCK);
        assertEquals(CarAction.LOCK, accepted.proposal().action());
        assertEquals(ControlDirection.UNLOCK, accepted.proposal().direction());
        assertEquals(ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL,
                ActionRouter.classifyVoice(accepted.proposal(), BrandConfig.GALAXY));
    }

    private static VoiceIngress.Accepted receive(VoiceIngress ingress, String key, long postedAt, long now,
                                                 long elapsed, MiHomeVoice.Command command) {
        return ingress.receive(BrandConfig.GALAXY,
                new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, key, postedAt, command.code, null, null),
                (source, brand) -> source == ModuleRegistry.Voice.MI_HOME, now, elapsed);
    }
}
