package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 (zero Robolectric) regression suite covering:
 * 1. Direct View.OnClickListener binding on AlertDialog BUTTON_POSITIVE so OEM ROMs (ColorOS /
 *    OriginOS / HyperOS) cannot pre-dismiss authorizationDialog before confirmAuthorization runs.
 * 2. Card reload synchronization in GalaxyWidgets.setListening(true) and stale displayedAuthorization
 *    resync in MainActivity.requestControlAuthorization() + explicit Toast when arming is blocked.
 * 3. Top warning banner ("立即开启") and save-time hint in "授权确认" when car control is not armed.
 */
public final class ControlAuthConfirmAndSheetBannerTest {

    @Test
    public void staleReloadedCardTriggersDisplayedAuthorizationResyncBeforeEnablePrompt() {
        GalaxyWidgets.Card initialCard = new GalaxyWidgets.Card(
                7, null, Collections.<GalaxyWidgets.Binding>emptyList());
        GalaxyWidgets.Card reloadedCard = new GalaxyWidgets.Card(
                7, null, Collections.<GalaxyWidgets.Binding>emptyList());

        ControlAuthorizationPrompt.Target staleDisplayed =
                new ControlAuthorizationPrompt.Target("veh_1", BrandConfig.GALAXY, initialCard, false, 1L);
        ControlAuthorizationPrompt.Target liveAfterReload =
                new ControlAuthorizationPrompt.Target("veh_1", BrandConfig.GALAXY, reloadedCard, false, 1L);

        assertFalse(ControlAuthorizationPrompt.enableOnly(staleDisplayed).applicableTo(liveAfterReload));
        assertTrue(ControlPolicy.needsDisplayedAuthorizationSync(staleDisplayed, liveAfterReload));
        assertTrue(ControlPolicy.needsDisplayedAuthorizationSync(null, liveAfterReload));
        assertFalse(ControlPolicy.needsDisplayedAuthorizationSync(liveAfterReload, liveAfterReload));
        assertTrue(ControlAuthorizationPrompt.enableOnly(liveAfterReload).applicableTo(liveAfterReload));

        ControlAuthorizationPrompt.Target alreadyArmed =
                new ControlAuthorizationPrompt.Target("veh_1", BrandConfig.GALAXY, reloadedCard, true, 2L);
        ControlAuthorizationPrompt.Target missingCard =
                new ControlAuthorizationPrompt.Target("veh_1", BrandConfig.GALAXY, null, false, 1L);
        assertFalse(ControlPolicy.needsDisplayedAuthorizationSync(staleDisplayed, alreadyArmed));
        assertFalse(ControlPolicy.needsDisplayedAuthorizationSync(staleDisplayed, missingCard));
        assertFalse(ControlPolicy.needsDisplayedAuthorizationSync(staleDisplayed, null));
    }

    @Test
    public void disarmedConfirmationBannerAndArmBlockedToastFollowControlState() {
        assertTrue(ControlPolicy.shouldShowDisarmedConfirmationBanner(false, false));
        assertFalse(ControlPolicy.shouldShowDisarmedConfirmationBanner(true, false));
        assertFalse(ControlPolicy.shouldShowDisarmedConfirmationBanner(false, true));
        assertFalse(ControlPolicy.shouldShowDisarmedConfirmationBanner(true, true));

        assertTrue(ControlPolicy.DISARMED_CONFIRMATION_BANNER_TEXT.contains("当前车控未开启"));
        assertEquals("立即开启", ControlPolicy.DISARMED_CONFIRMATION_BANNER_ACTION);
        assertTrue(ControlPolicy.DISARMED_CONFIRMATION_SAVED_HINT.contains("允许车控"));

        assertEquals(
                "请先核对广汽埃安官方 App 与适配包状态",
                ControlPolicy.resolveArmBlockedToast("广汽埃安", "  请先核对广汽埃安官方 App 与适配包状态  "));
        assertEquals(
                "请先核对广汽埃安卡片按钮和车况",
                ControlPolicy.resolveArmBlockedToast("广汽埃安", ""));
        assertEquals(
                "请先核对官方卡片按钮和车况",
                ControlPolicy.resolveArmBlockedToast(" ", null));
    }

    @Test
    public void mainActivityBindsPositiveButtonBeforeDismissAndWiresDisarmedBanner() throws IOException {
        String mainSrc = readPhoneJava("MainActivity.java");

        int promptStart = mainSrc.indexOf("private void showAuthorizationPrompt(");
        int confirmStart = mainSrc.indexOf("private void confirmAuthorization(");
        int bindWidgetStart = mainSrc.indexOf("private void bindWidget()");
        assertTrue(promptStart > 0 && confirmStart > promptStart && bindWidgetStart > confirmStart);

        String promptMethod = mainSrc.substring(promptStart, confirmStart);
        int getButtonIdx = promptMethod.indexOf("shown.getButton(AlertDialog.BUTTON_POSITIVE)");
        int setClickIdx = promptMethod.indexOf("positiveButton.setOnClickListener(");
        int callConfirmIdx = promptMethod.indexOf("confirmAuthorization(shown, prompt)");
        int explicitDismissIdx = promptMethod.indexOf("shown.dismiss()");
        assertTrue("showAuthorizationPrompt must grab BUTTON_POSITIVE after show()", getButtonIdx > 0);
        assertTrue("showAuthorizationPrompt must override View.OnClickListener directly", setClickIdx > getButtonIdx);
        assertTrue("confirmAuthorization must run synchronously before shown.dismiss()",
                callConfirmIdx > setClickIdx && explicitDismissIdx > callConfirmIdx);

        String confirmMethod = mainSrc.substring(confirmStart, bindWidgetStart);
        assertTrue(confirmMethod.contains("dialog != authorizationDialog"));
        assertTrue(confirmMethod.contains("!authorizationDialog.isShowing()"));
        assertTrue(confirmMethod.contains("ControlPolicy.resolveArmBlockedToast("));

        int reqStart = mainSrc.indexOf("private void requestControlAuthorization()");
        assertTrue(reqStart > 0 && reqStart < promptStart);
        String reqMethod = mainSrc.substring(reqStart, promptStart);
        assertTrue(reqMethod.contains("ControlPolicy.needsDisplayedAuthorizationSync(displayedAuthorization, liveTarget)"));
        assertTrue(reqMethod.contains("updateScreen();"));

        int sheetStart = mainSrc.indexOf("private void showControlConfirmationSettings()");
        int labelStart = mainSrc.indexOf("private String confirmationLabel(");
        assertTrue(sheetStart > 0 && labelStart > sheetStart);
        String sheetMethod = mainSrc.substring(sheetStart, labelStart);
        assertTrue(sheetMethod.contains("ControlPolicy.DISARMED_CONFIRMATION_BANNER_TEXT"));
        assertTrue(sheetMethod.contains("ControlPolicy.DISARMED_CONFIRMATION_BANNER_ACTION"));
        assertTrue(sheetMethod.contains("confirmationSheetRef[0].dismiss()"));
        assertTrue(sheetMethod.contains("requestControlAuthorization();"));
    }

    @Test
    public void galaxyWidgetsSetListeningUpdatesFlagBeforeReloadAndNotifiesOnChange() throws IOException {
        String widgetsSrc = readPhoneJava("GalaxyWidgets.java");
        int start = widgetsSrc.indexOf("void setListening(boolean active)");
        int end = widgetsSrc.indexOf("@Override public BrandConfig config()", start);
        assertTrue(start > 0 && end > start);

        String method = widgetsSrc.substring(start, end);
        int setFlagIdx = method.indexOf("listening = active;");
        int reloadIdx = method.indexOf("reloadCardView(current, info);");
        int onChangeIdx = method.indexOf("onChange.accept(current.id);");
        assertTrue("listening = active must precede reloadCardView to avoid re-entrancy",
                setFlagIdx > 0 && reloadIdx > setFlagIdx);
        assertTrue("setListening(true) must notify onChange after reloadCardView replaces Card",
                onChangeIdx > reloadIdx);
    }

    private static String readPhoneJava(String fileName) throws IOException {
        String rel = "src/main/java/com/otrong/carcontrol/phone/" + fileName;
        File candidate = new File(rel);
        if (!candidate.isFile()) {
            candidate = new File("android/app/" + rel);
        }
        FileInputStream in = new FileInputStream(candidate);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }
}
