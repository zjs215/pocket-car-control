package com.otrong.carcontrol.phone;

import android.view.Display;

/** Short, bounded, non-identifying trace shared by the binder and main threads of one attempt. */
final class JumpPreparation {
    record Screen(boolean deviceLocked, boolean keyguardLocked, boolean interactive, int state) {
        String blockedReason() {
            if (!deviceLocked || !keyguardLocked) return "手机尚未安全锁定";
            if (interactive) return "手机仍可交互";
            return switch (state) {
                case Display.STATE_OFF -> "";
                case Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND -> "主屏处于息屏显示，尚未完全关闭";
                case Display.STATE_ON -> "主屏仍亮着";
                default -> "主屏状态未就绪";
            };
        }

        String summary() {
            String display = switch (state) {
                case Display.STATE_OFF -> "OFF";
                case Display.STATE_ON -> "ON";
                case Display.STATE_DOZE -> "DOZE";
                case Display.STATE_DOZE_SUSPEND -> "DOZE_SUSPEND";
                default -> "OTHER(" + state + ")";
            };
            return "设备锁=" + deviceLocked + " 锁屏=" + keyguardLocked
                    + " 交互=" + interactive + " 主屏=" + display;
        }
    }

    enum Stage {
        QUEUED("入队", "尚未发起临时服务绑定"),
        BINDING("绑定", "未收到临时服务连接回调"),
        CONNECTED("连接", "临时服务尚未开始准备"),
        OPEN("服务", "临时服务初始化未完成"),
        PROBE("回收检查", "临时屏回收检查未完成"),
        CREATING("建屏", "临时屏创建未返回"),
        VALIDATING("验屏", "临时屏属性或亮屏状态未就绪"),
        REQUESTED("屏就绪", "临时页启动凭证尚未发出"),
        SENDING("请求页面", "临时页启动调用未返回"),
        SENT("发送返回", "未收到临时页创建回调"),
        CREATED("创建页面", "临时页尚未通过显示与会话校验"),
        ATTACHED("接入", "临时页尚未恢复"),
        RESUMED("恢复", "临时页尚未收到两帧回调"),
        DRAWING("两帧", "临时页尚未达到可见条件"),
        READY("可见", "临时页已就绪");

        final String label;
        final String waiting;
        Stage(String label, String waiting) { this.label = label; this.waiting = waiting; }
    }

    private final long started;
    private Stage last = Stage.QUEUED;
    private final StringBuilder trace = new StringBuilder();

    JumpPreparation(long started) { this.started = started; }

    long remaining(long now) { return Math.max(0, started + ShizukuJump.PREPARE_MS - now); }

    synchronized void mark(Stage stage, long now) {
        // A one-way service callback can arrive after the Activity or a synchronous relay request.
        if (stage.ordinal() <= last.ordinal()) return;
        last = stage;
        if (trace.length() > 0) trace.append(' ');
        trace.append(stage.label).append('+').append(now - started);
    }

    synchronized String timeoutReason() { return "临时屏幕准备超时，" + last.waiting; }
    synchronized String summary() { return trace.length() == 0 ? last.label : trace.toString(); }
}
