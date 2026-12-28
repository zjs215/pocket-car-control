package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java layout mode and 3-tab routing policy supporting lossless runtime switching and
 * 1:1 horizontal finger-tracking swipe paging between Scheme B 3-tab navigation
 * ({@code 座舱 · 无感 · 穿戴}) and classic single-page vertical scroll ({@code 经典直屏}).
 */
final class HomeLayoutMode {
    static final String PREF_LAYOUT_MODE = "home.layoutMode.v1";
    static final String PREF_ACTIVE_TAB = "home.activeTab.v1";
    static final int TAB_COUNT = 3;
    static final float SWIPE_COMMIT_THRESHOLD = 0.26f;
    static final float MAX_EDGE_OVERSCROLL = 0.20f;
    static final float EDGE_DAMPING_FACTOR = 0.18f;

    enum Mode {
        THREE_TAB("three_tab", "底部三栏", "座舱 · 无感 · 穿戴"),
        CLASSIC("classic", "经典直屏", "单页纵向直滚");

        final String key;
        final String shortTitle;
        final String subtitle;

        Mode(String key, String shortTitle, String subtitle) {
            this.key = key;
            this.shortTitle = shortTitle;
            this.subtitle = subtitle;
        }
    }

    enum Tab {
        COCKPIT("cockpit", "座舱"),
        SEAMLESS("seamless", "无感"),
        WEARABLE("wearable", "穿戴");

        final String key;
        final String label;

        Tab(String key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    enum DeepLinkTarget {
        COCKPIT_CONTROL,
        BLUETOOTH_KEY_NOTIFICATION,
        WEAR_INSTALLER_RETURN,
        ONBOARDING_WEAR_STEP
    }

    private HomeLayoutMode() {}

    static Mode parseMode(String raw) {
        if (Mode.CLASSIC.key.equalsIgnoreCase(raw == null ? "" : raw.trim())) {
            return Mode.CLASSIC;
        }
        return Mode.THREE_TAB;
    }

    static Mode fromPreferences(SharedPreferences prefs) {
        if (prefs == null) return Mode.THREE_TAB;
        return parseMode(prefs.getString(PREF_LAYOUT_MODE, Mode.THREE_TAB.key));
    }

    static void saveMode(SharedPreferences prefs, Mode mode) {
        if (prefs == null || mode == null) return;
        prefs.edit().putString(PREF_LAYOUT_MODE, mode.key).apply();
    }

    static Tab parseTab(String raw) {
        if (raw == null) return Tab.COCKPIT;
        String clean = raw.trim();
        for (Tab tab : Tab.values()) {
            if (tab.key.equalsIgnoreCase(clean)) {
                return tab;
            }
        }
        return Tab.COCKPIT;
    }

    static Tab activeTabFromPreferences(SharedPreferences prefs) {
        if (prefs == null) return Tab.COCKPIT;
        return parseTab(prefs.getString(PREF_ACTIVE_TAB, Tab.COCKPIT.key));
    }

    static void saveActiveTab(SharedPreferences prefs, Tab tab) {
        if (prefs == null || tab == null) return;
        prefs.edit().putString(PREF_ACTIVE_TAB, tab.key).apply();
    }

    static int tabIndex(Tab tab) {
        return tab == null ? 0 : tab.ordinal();
    }

    static Tab tabAt(int index) {
        Tab[] values = Tab.values();
        int clamped = Math.max(0, Math.min(values.length - 1, index));
        return values[clamped];
    }

    /**
     * Pure JVM-testable continuous deck position clamp in {@code [0f, 2f]} with damped rubber-band
     * resistance past the left edge of Cockpit ({@code < 0f}) and right edge of Wearable ({@code > 2f}).
     */
    static float clampDeckPosition(float rawPosition) {
        float maxIndex = TAB_COUNT - 1f;
        if (rawPosition < 0f) {
            return Math.max(-MAX_EDGE_OVERSCROLL, rawPosition * EDGE_DAMPING_FACTOR);
        }
        if (rawPosition > maxIndex) {
            return maxIndex + Math.min(MAX_EDGE_OVERSCROLL, (rawPosition - maxIndex) * EDGE_DAMPING_FACTOR);
        }
        return rawPosition;
    }

    /**
     * Pure JVM-testable horizontal swipe target resolver combining velocity fling and drag distance.
     */
    static int resolveSettleTabIndex(
            int startTabIndex,
            float currentPosition,
            float velocityXPxPerSec,
            float minFlingVelocityPxPerSec) {
        int maxIdx = TAB_COUNT - 1;
        int start = Math.max(0, Math.min(maxIdx, startTabIndex));
        float minFling = Math.max(180f, minFlingVelocityPxPerSec);

        if (Math.abs(velocityXPxPerSec) >= minFling) {
            if (velocityXPxPerSec < 0f && currentPosition >= start - 0.05f) {
                return Math.min(maxIdx, Math.max(start + 1, (int) Math.ceil(currentPosition - 0.08f)));
            }
            if (velocityXPxPerSec > 0f && currentPosition <= start + 0.05f) {
                return Math.max(0, Math.min(start - 1, (int) Math.floor(currentPosition + 0.08f)));
            }
        }

        float delta = currentPosition - start;
        if (Math.abs(delta) >= 1.0f) {
            return Math.max(0, Math.min(maxIdx, Math.round(currentPosition)));
        }
        if (delta >= SWIPE_COMMIT_THRESHOLD) {
            return Math.min(maxIdx, start + 1);
        }
        if (delta <= -SWIPE_COMMIT_THRESHOLD) {
            return Math.max(0, start - 1);
        }
        return start;
    }

    /**
     * Pure JVM-testable smooth interpolation of vertical scroll Y across the 3 tabs during a horizontal swipe,
     * preventing abrupt top-bar jumps while swiping between scrolled and unscrolled tabs.
     */
    static int interpolateHeaderScrollY(
            int cockpitScrollY,
            int seamlessScrollY,
            int wearableScrollY,
            float deckPosition) {
        float pos = Math.max(0f, Math.min(2f, deckPosition));
        if (pos <= 1f) {
            return Math.round(cockpitScrollY + (seamlessScrollY - cockpitScrollY) * pos);
        }
        float t = pos - 1f;
        return Math.round(seamlessScrollY + (wearableScrollY - seamlessScrollY) * t);
    }

    static boolean showsBottomNavBar(Mode mode) {
        return mode == Mode.THREE_TAB;
    }

    /**
     * Architecture Redline 1: Whenever the user switches to {@link Tab#SEAMLESS} or
     * {@link Tab#WEARABLE} in 3-tab mode, the primary cockpit ScrollView MUST stay
     * {@code View.VISIBLE} with {@code alpha = 0f} and touch/focus blocked rather than
     * {@code View.GONE} or {@code View.INVISIBLE}, keeping {@code KeepAliveWidgetContainer}
     * permanently laid out and live in the window tree.
     */
    static boolean shouldGhostKeepAliveCockpitScroll(Mode mode, Tab activeTab) {
        return mode == Mode.THREE_TAB && activeTab != Tab.COCKPIT;
    }

    static boolean showsFeatureTabOverlay(Mode mode, Tab activeTab) {
        return mode == Mode.THREE_TAB && activeTab != Tab.COCKPIT;
    }

    static boolean showsLedgerFloatingButton(Mode mode, Tab activeTab, boolean ledgerEnabled) {
        if (!ledgerEnabled) return false;
        return mode == Mode.CLASSIC || activeTab == Tab.COCKPIT;
    }

    static int extraBottomScrollPaddingDp(Mode mode) {
        return mode == Mode.THREE_TAB ? 78 : 0;
    }

    static int extraLedgerFabBottomMarginDp(Mode mode) {
        return mode == Mode.THREE_TAB ? 70 : 0;
    }

    static boolean showsFeaturePanel(
            Mode mode,
            Tab activeTab,
            HomeFeature feature,
            boolean classicUserChecked,
            boolean brandReadOnly) {
        if (feature == null) return false;
        boolean controlFeature = feature == HomeFeature.QUICK_TILES || feature == HomeFeature.VOICE;
        if (brandReadOnly && controlFeature) {
            return false;
        }
        if (mode == Mode.CLASSIC) {
            return classicUserChecked;
        }
        Tab tab = activeTab == null ? Tab.COCKPIT : activeTab;
        return switch (tab) {
            case COCKPIT -> false;
            case SEAMLESS -> feature == HomeFeature.BLUETOOTH_KEY
                    || feature == HomeFeature.VOICE
                    || feature == HomeFeature.NFC_AUTOMATION
                    || feature == HomeFeature.QUICK_TILES;
            case WEARABLE -> feature == HomeFeature.WEARABLE
                    || feature == HomeFeature.LOGS;
        };
    }

    static boolean showsFeaturePanelInDedicatedTab(
            Tab dedicatedTab,
            HomeFeature feature,
            boolean brandReadOnly) {
        if (dedicatedTab == null || feature == null) return false;
        return showsFeaturePanel(Mode.THREE_TAB, dedicatedTab, feature, true, brandReadOnly);
    }

    static List<HomeFeature> orderedFeaturesFor(Mode mode, Tab activeTab, List<HomeFeature> classicOrder) {
        if (mode == Mode.CLASSIC) {
            return classicOrder == null ? List.of(HomeFeature.values()) : List.copyOf(classicOrder);
        }
        Tab tab = activeTab == null ? Tab.COCKPIT : activeTab;
        return switch (tab) {
            case COCKPIT -> List.of();
            case SEAMLESS -> List.of(
                    HomeFeature.BLUETOOTH_KEY,
                    HomeFeature.VOICE,
                    HomeFeature.NFC_AUTOMATION,
                    HomeFeature.QUICK_TILES);
            case WEARABLE -> List.of(
                    HomeFeature.WEARABLE,
                    HomeFeature.LOGS);
        };
    }

    /**
     * Returns all 6 {@link HomeFeature}s in deterministic container order for 3-tab mode:
     * Seamless carrier cards first, followed by Wearable + co-located Runtime Logs.
     */
    static List<HomeFeature> threeTabContainerOrder() {
        List<HomeFeature> all = new ArrayList<>(6);
        all.add(HomeFeature.BLUETOOTH_KEY);
        all.add(HomeFeature.VOICE);
        all.add(HomeFeature.NFC_AUTOMATION);
        all.add(HomeFeature.QUICK_TILES);
        all.add(HomeFeature.WEARABLE);
        all.add(HomeFeature.LOGS);
        return all;
    }

    static Tab tabForDeepLink(DeepLinkTarget target) {
        if (target == null) return Tab.COCKPIT;
        return switch (target) {
            case BLUETOOTH_KEY_NOTIFICATION -> Tab.SEAMLESS;
            case WEAR_INSTALLER_RETURN, ONBOARDING_WEAR_STEP -> Tab.WEARABLE;
            case COCKPIT_CONTROL -> Tab.COCKPIT;
        };
    }

    static boolean shouldInterceptBackToCockpit(Mode mode, Tab activeTab, boolean hasOpenSubpage) {
        return !hasOpenSubpage && mode == Mode.THREE_TAB && activeTab != null && activeTab != Tab.COCKPIT;
    }
}
