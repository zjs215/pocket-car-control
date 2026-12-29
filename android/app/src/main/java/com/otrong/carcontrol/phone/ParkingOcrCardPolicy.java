package com.otrong.carcontrol.phone;

/**
 * Pure-Java 8 view-state policy for the top OCR card in {@link ParkingActivity}.
 *
 * <p>Separates two distinct visual density modes:
 * <ul>
 *   <li><b>Uninstalled / Setup states</b>: prominent onboarding guidance with full-width primary
 *       download/prepare CTA, Quark Netdisk + local {@code .ocrpack} import entry points, and
 *       clear offline instruction copy.</li>
 *   <li><b>Installed state</b>: compact single-row layout that yields first-screen space to the
 *       manual spot card by hiding the duplicate full-width {@code "拍照识别车位"} button, the
 *       full-width {@code "离线引擎 vX.Y.Z ..."} management button, and persistent photography
 *       tutorial copy, while toning down the top-right badge into a low-key secondary gray
 *       {@code "vX.Y.Z ›"} entry that opens the existing management bottom sheet.</li>
 * </ul>
 */
final class ParkingOcrCardPolicy {

    static final String TITLE_CAMERA_ACTION = "拍照识别车位";
    static final String TITLE_CAMERA_RECOGNIZING = "正在识别车位…";
    static final String CTA_UNINSTALLED_PREPARE = "拍照识别车位（首次准备离线引擎）";
    static final String CTA_CHECKING = "正在检查离线识别引擎…";
    static final String CTA_CANCEL_DOWNLOAD = "取消下载离线识别引擎";
    static final String CTA_VERIFYING_IMPORT = "正在验签并导入引擎…";

    static final String BADGE_CHECKING = "检查中";
    static final String BADGE_DOWNLOADING = "下载中";
    static final String BADGE_IMPORTING = "验签中";
    static final String BADGE_ON_DEMAND = "首次按需加载";
    static final String BADGE_INSTALLED_FALLBACK = "引擎管理 ›";

    static final String UNINSTALLED_GUIDANCE_COPY =
            "支持在线一键下载或从夸克网盘导入 .ocrpack（免谷歌服务，纯本机识别）；地库无网也可直接在下方填写。";
    static final String RECOGNIZING_PROGRESS_COPY = "正在本机离线识别车位…";

    enum Phase {
        CHECKING,
        DOWNLOADING,
        IMPORTING,
        UNINSTALLED,
        INSTALLED
    }

    enum BadgeTone {
        /** Non-clickable neutral muted status pill (e.g. "首次按需加载", "检查中"). */
        MUTED_STATIC,
        /** Active in-flight progress pill (e.g. "下载中", "验签中"). */
        ACCENT_PROGRESS,
        /** Low-key secondary gray / subtle translucent tappable entry (e.g. "v1.0.0 ›", no bright-blue fill). */
        MUTED_ACTION
    }

    static final class UiSpec {
        final Phase phase;
        final boolean compactInstalledMode;
        final String primaryTitle;
        final boolean primaryActionClickable;
        final boolean primaryActionEnabled;
        final String primaryContentDescription;

        final String badgeLabel;
        final BadgeTone badgeTone;
        final boolean badgeClickable;
        final String badgeContentDescription;

        final boolean cameraButtonVisible;
        final boolean cameraButtonEnabled;
        final boolean cameraButtonActivated;
        final String cameraButtonText;

        final boolean setupRowVisible;
        final boolean engineManageButtonVisible;
        final String engineManageButtonText;

        final String infoText;
        final boolean infoVisible;

        UiSpec(
                Phase phase,
                boolean compactInstalledMode,
                String primaryTitle,
                boolean primaryActionClickable,
                boolean primaryActionEnabled,
                String primaryContentDescription,
                String badgeLabel,
                BadgeTone badgeTone,
                boolean badgeClickable,
                String badgeContentDescription,
                boolean cameraButtonVisible,
                boolean cameraButtonEnabled,
                boolean cameraButtonActivated,
                String cameraButtonText,
                boolean setupRowVisible,
                boolean engineManageButtonVisible,
                String engineManageButtonText,
                String infoText) {
            this.phase = phase;
            this.compactInstalledMode = compactInstalledMode;
            this.primaryTitle = primaryTitle;
            this.primaryActionClickable = primaryActionClickable;
            this.primaryActionEnabled = primaryActionEnabled;
            this.primaryContentDescription = primaryContentDescription;
            this.badgeLabel = badgeLabel;
            this.badgeTone = badgeTone;
            this.badgeClickable = badgeClickable;
            this.badgeContentDescription = badgeContentDescription;
            this.cameraButtonVisible = cameraButtonVisible;
            this.cameraButtonEnabled = cameraButtonEnabled;
            this.cameraButtonActivated = cameraButtonActivated;
            this.cameraButtonText = cameraButtonText;
            this.setupRowVisible = setupRowVisible;
            this.engineManageButtonVisible = engineManageButtonVisible;
            this.engineManageButtonText = engineManageButtonText;
            this.infoText = infoText == null ? "" : infoText;
            this.infoVisible = !this.infoText.isEmpty();
        }
    }

    private ParkingOcrCardPolicy() {}

    static UiSpec resolveTransitionalState(Phase phase, String currentInfoText) {
        String preservedInfo = normalizeTransientInfo(currentInfoText, false);
        if (phase == Phase.DOWNLOADING) {
            return new UiSpec(
                    Phase.DOWNLOADING,
                    false,
                    TITLE_CAMERA_ACTION,
                    false,
                    true,
                    null,
                    BADGE_DOWNLOADING,
                    BadgeTone.ACCENT_PROGRESS,
                    false,
                    null,
                    true,
                    true,
                    false,
                    CTA_CANCEL_DOWNLOAD,
                    false,
                    false,
                    "",
                    preservedInfo);
        }
        if (phase == Phase.IMPORTING) {
            return new UiSpec(
                    Phase.IMPORTING,
                    false,
                    TITLE_CAMERA_ACTION,
                    false,
                    true,
                    null,
                    BADGE_IMPORTING,
                    BadgeTone.ACCENT_PROGRESS,
                    false,
                    null,
                    true,
                    false,
                    false,
                    CTA_VERIFYING_IMPORT,
                    false,
                    false,
                    "",
                    preservedInfo);
        }
        return new UiSpec(
                Phase.CHECKING,
                false,
                TITLE_CAMERA_ACTION,
                false,
                true,
                null,
                BADGE_CHECKING,
                BadgeTone.MUTED_STATIC,
                false,
                null,
                true,
                false,
                false,
                CTA_CHECKING,
                false,
                false,
                "",
                preservedInfo);
    }

    static UiSpec resolveInventoryState(
            boolean ready,
            boolean arm64Supported,
            String activeVersion,
            int installedPackCount,
            boolean recognizingPhoto,
            boolean resetInfo,
            String currentInfoText,
            String explicitMessage) {
        int safeCount = Math.max(0, installedPackCount);
        String cleanVersion = activeVersion == null ? "" : activeVersion.trim();
        String cleanExplicit = explicitMessage == null ? "" : explicitMessage.trim();

        if (ready) {
            String primaryTitle = recognizingPhoto ? TITLE_CAMERA_RECOGNIZING : TITLE_CAMERA_ACTION;
            boolean primaryClickable = !recognizingPhoto;
            String primaryDesc = recognizingPhoto ? "正在本机离线识别车位" : TITLE_CAMERA_ACTION;

            boolean hasManageablePacks = safeCount > 0;
            String badgeLabel = !cleanVersion.isEmpty()
                    ? ("v" + cleanVersion + " ›")
                    : (hasManageablePacks ? BADGE_INSTALLED_FALLBACK : "纯本机");
            BadgeTone badgeTone = hasManageablePacks ? BadgeTone.MUTED_ACTION : BadgeTone.MUTED_STATIC;
            boolean badgeClickable = hasManageablePacks && !recognizingPhoto;
            String badgeDesc = hasManageablePacks
                    ? formatInstalledBadgeContentDescription(cleanVersion, safeCount)
                    : null;

            String infoText;
            if (recognizingPhoto) {
                infoText = RECOGNIZING_PROGRESS_COPY;
            } else if (!cleanExplicit.isEmpty()) {
                infoText = cleanExplicit;
            } else if (resetInfo) {
                // Suppress persistent 2-line photography tutorial copy when OCR engine is installed.
                infoText = "";
            } else {
                infoText = normalizeTransientInfo(currentInfoText, true);
            }

            return new UiSpec(
                    Phase.INSTALLED,
                    true,
                    primaryTitle,
                    primaryClickable,
                    !recognizingPhoto,
                    primaryDesc,
                    badgeLabel,
                    badgeTone,
                    badgeClickable,
                    badgeDesc,
                    false,
                    false,
                    false,
                    "",
                    false,
                    false,
                    "",
                    infoText);
        }

        boolean showResidualManage = safeCount > 0;
        String residualManageText = showResidualManage
                ? ("管理已安装引擎（共 " + safeCount + " 个版本） ›")
                : "";
        String infoText;
        if (!cleanExplicit.isEmpty()) {
            infoText = cleanExplicit;
        } else if (resetInfo) {
            infoText = UNINSTALLED_GUIDANCE_COPY;
        } else {
            infoText = normalizeTransientInfo(currentInfoText, false);
        }

        return new UiSpec(
                Phase.UNINSTALLED,
                false,
                TITLE_CAMERA_ACTION,
                false,
                true,
                null,
                BADGE_ON_DEMAND,
                BadgeTone.MUTED_STATIC,
                false,
                null,
                true,
                true,
                true,
                CTA_UNINSTALLED_PREPARE,
                arm64Supported,
                showResidualManage,
                residualManageText,
                infoText);
    }

    static String formatInstalledBadgeContentDescription(String activeVersion, int installedPackCount) {
        String cleanVersion = activeVersion == null ? "" : activeVersion.trim();
        if (cleanVersion.isEmpty()) {
            return "离线识别引擎管理，点击切换版本、导入或清理缓存";
        }
        if (installedPackCount > 1) {
            return "离线识别引擎 v" + cleanVersion
                    + "（共 " + installedPackCount + " 个版本），点击切换版本、导入或清理缓存";
        }
        return "离线识别引擎 v" + cleanVersion + "，点击切换版本、导入或清理缓存";
    }

    private static String normalizeTransientInfo(String currentInfoText, boolean dropUninstalledGuidance) {
        if (currentInfoText == null) {
            return "";
        }
        String trimmed = currentInfoText.trim();
        if (dropUninstalledGuidance && UNINSTALLED_GUIDANCE_COPY.equals(trimmed)) {
            return "";
        }
        return trimmed;
    }
}
