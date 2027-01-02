package com.otrong.carcontrol.phone;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/** Main-thread, process-local presentation only. Never consult receipts for dispatch or authorization. */
final class ControlReceipts {
    enum Stage {
        WAITING("已转交官方，等待回读"), UNKNOWN("转交结果未知，请到官方应用核对"),
        BLOCKED("官方按钮不可用，未转交"), CONFIRM("请在官方组件核对确认"),
        SUBMITTED("已提交确认，结果待核对"), FAILURE("官方组件报告失败"),
        VERIFIED("小组件回读符合目标"), REFRESHED("车况已刷新"),
        UPDATED(WidgetReadBackJudge.PENDING_CONFIRM_PROMPT),
        TIMEOUT("回读超时，请刷新核对"), INTERRUPTED("已停止核对");
        final String text;
        Stage(String text) { this.text = text; }
    }

    static final class Entry {
        private final String vehicleId;
        private final long time;
        private final String label;
        private Stage stage;

        private Entry(String vehicleId, long time, String label, Stage stage) {
            this.vehicleId = vehicleId;
            this.time = time;
            this.label = label;
            this.stage = stage;
        }

        void finish(Stage result) {
            if (stage == Stage.WAITING || stage == Stage.SUBMITTED) stage = result;
        }

        void upgradeAfterFollowUpRefresh(Stage refreshedStage) {
            if ((stage == Stage.UPDATED || stage == Stage.TIMEOUT)
                    && (refreshedStage == Stage.VERIFIED
                            || refreshedStage == Stage.REFRESHED
                            || refreshedStage == Stage.FAILURE)) {
                stage = refreshedStage;
            }
        }

        String line() {
            String clock = new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(new Date(time));
            return clock + " · " + label + " · " + stage.text;
        }
    }

    private final ArrayDeque<Entry> history = new ArrayDeque<>();

    Entry begin(String vehicleId, long time, String label, Stage stage) {
        Entry item = new Entry(vehicleId, time, label, stage);
        if (vehicleId == null || vehicleId.isBlank()) return item;
        history.addFirst(item);
        int count = 0;
        for (var it = history.iterator(); it.hasNext();) {
            if (vehicleId.equals(it.next().vehicleId) && ++count > 5) it.remove();
        }
        if (history.size() > 50) history.removeLast();
        return item;
    }

    String render(String vehicleId, boolean latestOnly) {
        StringBuilder out = new StringBuilder();
        for (Entry item : history) {
            if (!item.vehicleId.equals(vehicleId)) continue;
            if (out.length() > 0) out.append("\n\n");
            out.append(item.line());
            if (latestOnly) break;
        }
        return out.toString();
    }

    static Stage outcome(boolean confirming, boolean submitted, boolean failed,
                         boolean verified, boolean updated, boolean timedOut) {
        if (failed) return Stage.FAILURE;
        if (confirming) return submitted ? Stage.SUBMITTED : Stage.CONFIRM;
        if (verified && updated && !timedOut) return Stage.VERIFIED;
        if (timedOut) return Stage.TIMEOUT;
        return updated ? Stage.UPDATED : Stage.UNKNOWN;
    }

    static Stage outcomeForVerdict(boolean confirming, boolean submitted, boolean failed,
                                   WidgetReadBackJudge.Verdict verdict,
                                   boolean widgetUpdated, boolean timedOut) {
        if (failed || verdict == WidgetReadBackJudge.Verdict.OFFICIAL_FAILURE) return Stage.FAILURE;
        if (confirming) return submitted ? Stage.SUBMITTED : Stage.CONFIRM;
        if (verdict == WidgetReadBackJudge.Verdict.TARGET_MATCHED) return Stage.VERIFIED;
        if (verdict == WidgetReadBackJudge.Verdict.REFRESHED_CONTENT_CHANGED) return Stage.REFRESHED;
        if (verdict == WidgetReadBackJudge.Verdict.REDRAWN_PENDING_CONFIRM) return Stage.UPDATED;
        if (timedOut) return Stage.TIMEOUT;
        return widgetUpdated ? Stage.UPDATED : Stage.UNKNOWN;
    }
}
