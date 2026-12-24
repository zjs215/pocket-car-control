package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class UnlistedWidgetAdvisorTest {

    @Test
    public void resolvesGridSpecsFromPixelsExplicitNamesAndTargetCellsWithAdaptiveHostHeight() {
        // Real VW Anhui (FB-261224-PZJA): 1050x1101 px on 480dpi (density 3.0) -> 350x367dp -> 4x4, 320dp host
        UnlistedWidgetAdvisor.GridSpec vwBig = UnlistedWidgetAdvisor.resolveGridSpec(
                1050, 1101, 0, 0, 3.0f,
                "大众安徽",
                "com.dssomobile.oneapp.widget_provider.big.OneAppWidgetBigProvider",
                "car_layout_big_new");
        assertEquals(4, vwBig.cols());
        assertEquals(4, vwBig.rows());
        assertEquals(350, vwBig.widthDp());
        assertEquals(367, vwBig.heightDp());
        assertEquals("4×4", vwBig.gridBadge());
        assertTrue(vwBig.isFullControlSize());
        assertTrue(vwBig.isLargeOverviewSize());
        assertEquals(320, vwBig.recommendedHostHeightDp());

        // Reversed OEM naming (2x4 horizontal card: 870x360 px @ 3.0 -> 290x120dp -> oriented to 4x2)
        UnlistedWidgetAdvisor.GridSpec audiHorizontal = UnlistedWidgetAdvisor.resolveGridSpec(
                870, 360, 0, 0, 3.0f,
                "奥迪车况",
                "com.timanetworks.audisuper.CarWidget2x4Provider",
                "widget_car_2x4");
        assertEquals("4×2", audiHorizontal.gridBadge());
        assertTrue(audiHorizontal.isFullControlSize());
        assertEquals(172, audiHorizontal.recommendedHostHeightDp());

        // 2x2 mini card (330x330 px @ 3.0 -> 110x110dp)
        UnlistedWidgetAdvisor.GridSpec mini2x2 = UnlistedWidgetAdvisor.resolveGridSpec(
                330, 330, 0, 0, 3.0f,
                "安吉星快捷",
                "com.shanghaionstar.widget.SmallWidgetProvider",
                "widget_small_2x2");
        assertEquals("2×2", mini2x2.gridBadge());
        assertTrue(mini2x2.isMiniCard());
        assertFalse(mini2x2.isFullControlSize());

        // Android 12+ explicit targetCellWidth / targetCellHeight takes top precedence
        UnlistedWidgetAdvisor.GridSpec api31Cells = UnlistedWidgetAdvisor.resolveGridSpec(
                720, 320, 4, 2, 2.75f, "车控", "com.oem.CarProvider", "glance_app_widget_stub");
        assertEquals("4×2", api31Cells.gridBadge());
    }

    @Test
    public void ranksRecommendedVehicleWidgetsAboveMiniAuxiliaryAndDailyAppsWithSiblingGuidance() {
        List<UnlistedWidgetAdvisor.CandidateInput> inputs = List.of(
                // 0: WeChat daily utility
                new UnlistedWidgetAdvisor.CandidateInput(
                        0, "微信", "微信快捷方式", "com.tencent.mm",
                        "com.tencent.mm.WidgetProvider", "mm_widget",
                        750, 330, 0, 0, 3.0f, false, true, false, false, "", false),
                // 1: VW Anhui 2x2 small card
                new UnlistedWidgetAdvisor.CandidateInput(
                        1, "大众安徽", "大众安徽小卡", "com.dssomobile.oneApp",
                        "com.dssomobile.oneapp.smail.OneAppWidgetSmallProvider", "car_layout_small",
                        330, 330, 0, 0, 3.0f, false, true, false, false, "", false),
                // 2: VW Anhui auxiliary charging-station widget
                new UnlistedWidgetAdvisor.CandidateInput(
                        2, "大众安徽", "附近充电站", "com.dssomobile.oneApp",
                        "com.dssomobile.oneapp.station.StationWidgetProvider", "station_layout_4x2",
                        750, 330, 0, 0, 3.0f, false, true, false, false, "", false),
                // 3: VW Anhui 4x2 medium control card
                new UnlistedWidgetAdvisor.CandidateInput(
                        3, "大众安徽", "爱车车控", "com.dssomobile.oneApp",
                        "com.dssomobile.oneapp.mid.OneAppWidgetMidProvider", "car_layout_mid",
                        840, 390, 0, 0, 3.0f, false, true, false, false, "", false),
                // 4: VW Anhui 4x4 big full-function card
                new UnlistedWidgetAdvisor.CandidateInput(
                        4, "大众安徽", "车辆全功能概览", "com.dssomobile.oneApp",
                        "com.dssomobile.oneapp.big.OneAppWidgetBigProvider", "car_layout_big_new",
                        1050, 1101, 0, 0, 3.0f, false, true, false, false, "", false),
                // 5: System clock widget
                new UnlistedWidgetAdvisor.CandidateInput(
                        5, "时钟", "数字时钟", "com.android.deskclock",
                        "com.android.alarmclock.DigitalAppWidgetProvider", "digital_widget",
                        750, 330, 0, 0, 3.0f, false, true, false, false, "", true)
        );

        List<UnlistedWidgetAdvisor.CandidateAdvice> advices = UnlistedWidgetAdvisor.evaluateCandidates(inputs);
        assertEquals(6, advices.size());

        // Daily & system widgets classified as SYSTEM_OR_DAILY
        assertEquals(UnlistedWidgetAdvisor.Tier.SYSTEM_OR_DAILY, advices.get(0).tier());
        assertEquals(UnlistedWidgetAdvisor.Tier.SYSTEM_OR_DAILY, advices.get(5).tier());

        // 2x2 small card & station widget point directly to 4x4 big vehicle sibling (index 4)
        UnlistedWidgetAdvisor.CandidateAdvice smallAdv = advices.get(1);
        assertEquals(UnlistedWidgetAdvisor.Tier.SUBOPTIMAL_MINI, smallAdv.tier());
        assertTrue(smallAdv.shouldWarnBeforeBind());
        assertEquals(4, smallAdv.recommendedSiblingIndex());
        assertTrue(smallAdv.recommendedSiblingTitle().contains("4×4"));

        UnlistedWidgetAdvisor.CandidateAdvice stationAdv = advices.get(2);
        assertEquals(UnlistedWidgetAdvisor.Tier.NON_CONTROL, stationAdv.tier());
        assertTrue(stationAdv.shouldWarnBeforeBind());
        assertEquals(4, stationAdv.recommendedSiblingIndex());

        // Both 4x2 and 4x4 vehicle cards are RECOMMENDED and cross-reference each other in guidance
        assertEquals(UnlistedWidgetAdvisor.Tier.RECOMMENDED, advices.get(3).tier());
        assertEquals(UnlistedWidgetAdvisor.Tier.RECOMMENDED, advices.get(4).tier());
        assertTrue(advices.get(4).guidanceReason().contains("4×4"));
        assertTrue(advices.get(3).guidanceReason().contains("4×4"));

        // Default filter selects RECOMMENDED_FOCUS and excludes WeChat, system clock, and charging station
        assertEquals(UnlistedWidgetAdvisor.PickerFilter.RECOMMENDED_FOCUS,
                UnlistedWidgetAdvisor.defaultFilterFor(advices));
        assertFalse(advices.get(0).matchesFilter(UnlistedWidgetAdvisor.PickerFilter.RECOMMENDED_FOCUS));
        assertFalse(advices.get(2).matchesFilter(UnlistedWidgetAdvisor.PickerFilter.RECOMMENDED_FOCUS));
        assertTrue(advices.get(4).matchesFilter(UnlistedWidgetAdvisor.PickerFilter.RECOMMENDED_FOCUS));

        // Ranking puts 4x4 & 4x2 RECOMMENDED at top, SYSTEM_OR_DAILY at bottom
        List<UnlistedWidgetAdvisor.CandidateAdvice> sorted = new ArrayList<>(advices);
        sorted.sort(UnlistedWidgetAdvisor.rankingComparator(inputs));
        assertEquals(4, sorted.get(0).index());
        assertEquals(3, sorted.get(1).index());
        assertEquals(UnlistedWidgetAdvisor.Tier.SYSTEM_OR_DAILY, sorted.get(sorted.size() - 1).tier());
    }

    @Test
    public void auditsUnloggedGateMiniSiblingAndReadySnapshotsAccurately() {
        List<UnlistedWidgetAdvisor.CandidateInput> inputs = List.of(
                new UnlistedWidgetAdvisor.CandidateInput(
                        0, "安吉星", "安吉星 2x2", "com.shanghaionstar",
                        "com.shanghaionstar.SmallProvider", "small_2x2",
                        330, 330, 0, 0, 3.0f, false, true, false, false, "", false),
                new UnlistedWidgetAdvisor.CandidateInput(
                        1, "安吉星", "安吉星车控 4x2", "com.shanghaionstar",
                        "com.shanghaionstar.Control4x2Provider", "control_4x2",
                        840, 390, 0, 0, 3.0f, false, true, false, false, "", false)
        );
        List<UnlistedWidgetAdvisor.CandidateAdvice> advices = UnlistedWidgetAdvisor.evaluateCandidates(inputs);

        // Case 1: Unlogged gate visible (modeled after FB-261224-PZJA)
        String pzjaUnloggedJson = """
                {
                  "schema": "pcc-widget-snapshot/v1",
                  "environment": {"densityDpi": 480, "hostWidthDp": 330, "hostHeightDp": 320},
                  "target": {
                    "source": "PROBE_SANDBOX",
                    "brandId": "UNLISTED",
                    "appLabel": "大众安徽",
                    "packageName": "com.dssomobile.oneApp",
                    "provider": "com.dssomobile.oneapp.big.OneAppWidgetBigProvider",
                    "minWidthDp": 1050,
                    "minHeightDp": 1101,
                    "initialLayout": "car_layout_big_new"
                  },
                  "icons": {},
                  "frames": [{
                    "label": "frame_a",
                    "rootLayout": "ids_widget_layout_big",
                    "revision": 1,
                    "rootSizePx": [900, 900],
                    "nodes": [
                      {"path": "0", "cls": "FrameLayout", "vis": "V", "id": "widget_root", "click": true, "bounds": [0,0,1000,1000]},
                      {"path": "0/0", "cls": "RelativeLayout", "vis": "G", "id": "ll_status_login"},
                      {"path": "0/1", "cls": "FrameLayout", "vis": "V", "id": "ll_status_no_login", "bounds": [50,350,900,300], "hints": ["unavailable_gate"]},
                      {"path": "0/1/0", "cls": "TextView", "vis": "V", "id": "tv_status_no_login", "text": "<CN:8>", "bounds": [200,440,600,120], "hints": ["unavailable_gate"]}
                    ]
                  }]
                }
                """;
        UnlistedWidgetAdvisor.SnapshotAudit unloggedAudit =
                UnlistedWidgetAdvisor.auditSnapshot(pzjaUnloggedJson, 3.0f, inputs, advices);
        assertEquals(UnlistedWidgetAdvisor.AuditLevel.NEEDS_ATTENTION, unloggedAudit.level());
        assertTrue(unloggedAudit.unloggedOrUnavailableGate());
        assertTrue(unloggedAudit.shouldPromptBeforeSubmit());
        assertEquals("4×4", unloggedAudit.grid().gridBadge());

        // Case 2: 2x2 card with 0 child control buttons while 4x2 sibling exists
        String onstar2x2Json = """
                {
                  "schema": "pcc-widget-snapshot/v1",
                  "environment": {"densityDpi": 480},
                  "target": {
                    "source": "PROBE_SANDBOX",
                    "brandId": "UNLISTED",
                    "appLabel": "安吉星",
                    "packageName": "com.shanghaionstar",
                    "provider": "com.shanghaionstar.SmallProvider",
                    "minWidthDp": 110,
                    "minHeightDp": 110,
                    "initialLayout": "small_2x2"
                  },
                  "icons": {},
                  "frames": [{
                    "label": "frame_a",
                    "rootLayout": "small_2x2",
                    "revision": 2,
                    "rootSizePx": [330, 330],
                    "nodes": [
                      {"path": "0", "cls": "FrameLayout", "vis": "V", "click": true, "bounds": [0,0,1000,1000]},
                      {"path": "0/0", "cls": "TextView", "vis": "V", "id": "tv_range", "text": "<NUM:3> km", "bounds": [100,300,800,300], "hints": ["energy_or_range"]}
                    ]
                  }]
                }
                """;
        UnlistedWidgetAdvisor.SnapshotAudit miniAudit =
                UnlistedWidgetAdvisor.auditSnapshot(onstar2x2Json, 3.0f, inputs, advices);
        assertEquals(UnlistedWidgetAdvisor.AuditLevel.NEEDS_ATTENTION, miniAudit.level());
        assertTrue(miniAudit.hasBetterSibling());
        assertEquals(1, miniAudit.betterSiblingIndex());
        assertTrue(miniAudit.shouldPromptBeforeSubmit());

        // Case 3: Ready 4x2 widget with telemetry + 4 control buttons + icons
        String ready4x2Json = """
                {
                  "schema": "pcc-widget-snapshot/v1",
                  "environment": {"densityDpi": 480},
                  "target": {
                    "source": "PROBE_SANDBOX",
                    "brandId": "UNLISTED",
                    "appLabel": "安吉星",
                    "packageName": "com.shanghaionstar",
                    "provider": "com.shanghaionstar.Control4x2Provider",
                    "minWidthDp": 280,
                    "minHeightDp": 130,
                    "initialLayout": "control_4x2"
                  },
                  "icons": {
                    "ic_1": {"digest16": "aaaa:1111", "png48": "iVBORw0KGgo="},
                    "ic_2": {"digest16": "bbbb:2222", "png48": "iVBORw0KGgo="}
                  },
                  "frames": [{
                    "label": "frame_a",
                    "rootLayout": "control_4x2",
                    "revision": 3,
                    "rootSizePx": [900, 420],
                    "nodes": [
                      {"path": "0", "cls": "LinearLayout", "vis": "V", "bounds": [0,0,1000,1000]},
                      {"path": "0/0", "cls": "TextView", "vis": "V", "id": "tv_soc", "text": "<NUM:2>%", "bounds": [50,80,220,140], "hints": ["vehicle_status"]},
                      {"path": "0/1", "cls": "ProgressBar", "vis": "V", "id": "pb_soc", "bounds": [50,240,360,60], "progress": {"min":0,"max":100,"val":78,"indeterminate":false}},
                      {"path": "0/2", "cls": "ImageView", "vis": "V", "id": "iv_car_img", "bounds": [520,60,420,450], "imageSkipped": "LARGE_HERO_IMAGE"},
                      {"path": "0/3", "cls": "LinearLayout", "vis": "V", "id": "btn_lock", "click": true, "text": "车锁", "iconRef": "ic_1", "bounds": [50,650,200,260], "hints": ["clickable_target"]},
                      {"path": "0/4", "cls": "LinearLayout", "vis": "V", "id": "btn_ac", "click": true, "text": "空调", "iconRef": "ic_2", "bounds": [290,650,200,260], "hints": ["clickable_target"]}
                    ]
                  }]
                }
                """;
        UnlistedWidgetAdvisor.SnapshotAudit readyAudit =
                UnlistedWidgetAdvisor.auditSnapshot(ready4x2Json, 3.0f, inputs, advices);
        assertEquals(UnlistedWidgetAdvisor.AuditLevel.READY, readyAudit.level());
        assertFalse(readyAudit.shouldPromptBeforeSubmit());
        assertEquals(2, readyAudit.childClickableCount());
        assertEquals(2, readyAudit.iconCount());

        // Wireframe compilation produces clean visual nodes with progress, hero placeholder, and buttons
        List<UnlistedWidgetAdvisor.WireframeFrame> wireframes =
                UnlistedWidgetAdvisor.compileWireframeFrames(ready4x2Json);
        assertEquals(1, wireframes.size());
        UnlistedWidgetAdvisor.WireframeFrame wf = wireframes.get(0);
        assertEquals(2, wf.childClickableCount());
        assertTrue(wf.nodes().stream().anyMatch(UnlistedWidgetAdvisor.WireframeNode::heroImagePlaceholder));
        assertTrue(wf.nodes().stream().anyMatch(n -> Integer.valueOf(78).equals(n.progressPercent())));
        assertTrue(wf.nodes().stream().anyMatch(n -> n.clickable() && "车锁".equals(n.labelText())));
        String prefill = "申请适配未收录品牌小组件：安吉星 (v11.2.2) [com.shanghaionstar]，点击动作跳官方 App 前台：否。";
        String enriched = UnlistedWidgetAdvisor.mergeAdaptSummaryWithSpec(
                prefill, "com.shanghaionstar.Control4x2Provider", readyAudit);
        assertTrue(enriched.contains("所选组件规格：Control4x2Provider · 4×2 · 280×130dp · 2键/2图标/1帧 (体检通过)"));
        // Re-merging replaces the spec line cleanly without duplication
        String remerged = UnlistedWidgetAdvisor.mergeAdaptSummaryWithSpec(
                enriched + "\n车型：凯迪拉克 CT5", "com.shanghaionstar.Control4x2Provider", readyAudit);
        assertEquals(1, remerged.split("所选组件规格：", -1).length - 1);
        assertTrue(remerged.endsWith("车型：凯迪拉克 CT5"));
    }
}
