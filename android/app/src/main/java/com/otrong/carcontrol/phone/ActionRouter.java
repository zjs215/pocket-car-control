package com.otrong.carcontrol.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.KeyguardManager;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import com.otrong.carcontrol.phone.MiHomeVoiceStatus.ControlStage;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** The phone core is the only caller allowed to dispatch a resolved control. */
final class ActionRouter {
    private static final String TAG = "GarageApp";
    private static final int CONFIRM_NOTICE = 2;
    private static final String CONFIRM_CHANNEL = "galaxy_confirmation";
    private static final String UNMAPPED = "请在手机核对银河小组件配置";
    private static final String DISPATCHED = "已发送命令";
    private static final long CONTROL_WAIT_MS = 5_000;
    private static final long LOCK_READBACK_MS = 12_000;
    private static final long LOCK_CONFIRM_MS = 60_000;
    private static final long LOCK_RESULT_VISIBLE_MS = 120_000;

    enum ControlPause {
        NONE("", ""),
        DISPATCH("blocked", "正在同步银河车况"),
        FUNCTION("blocked", "该功能正在处理中"),
        PHONE_CONFIRM("phone_confirm", "请在手机确认银河操作"),
        WIDGET_UPDATE("blocked", "已处理，等待银河更新");

        final String status;
        final String message;

        ControlPause(String status, String message) {
            this.status = status;
            this.message = message;
        }
    }

    enum VoiceRoute { REJECTED, TEST, CONFIRMATION_PAGE, LEGACY_MI_HOME_CONTROL }
    private enum LegacyEntry { MI_HOME, WEAR, PHONE_KEY, PROXIMITY }

    private record AuthorizedTarget(LegacyEntry entry, WearTransport.Session session, CarAction action,
                                    BrandAdapter.Target target, LynkConfirmation expected, String voiceTitle) {}
    private record VoiceObservation(String title, long previousReadingAt) {}
    private record Dispatch(int cardId, CarAction action, String slot, String targetKey,
                            LegacyLynkConfirmation.Attempt lynkAttempt, VoiceObservation voice,
                            ControlDirection phoneLockDirection, LegacyEntry entry) {}
    private final class PendingControl {
        final Dispatch dispatch;
        final String function;
        final boolean exclusive;
        final boolean clicked;
        final Runnable timeout = () -> finishControlObservation(this, false);
        boolean sharedConfirmation;

        PendingControl(Dispatch dispatch, String function, boolean exclusive, boolean clicked) {
            this.dispatch = dispatch;
            this.function = function;
            this.exclusive = exclusive;
            this.clicked = clicked;
        }
    }
    record DispatchResult(String state, String note) {}
    record ProximityLockCheck(BrandAdapter.Target widget, GalaxyKeyNotifications.Button notice,
                              String reason, boolean needsRefresh) {
        ProximityLockCheck(String reason) { this(null, null, reason, false); }

        boolean ready() { return widget != null || notice != null; }
    }
    private record RequestKey(ModuleRegistry.Wear transport, String device, String id) {}
    private record Receipt(BandMessage request, String state, String note, LockOperation lock) {}
    private record LockPeer(ModuleRegistry.Wear transport, String node) {
        static LockPeer of(WearTransport.Session session) {
            return new LockPeer(session.transport(), session.node());
        }
    }

    private static final class LockOperation {
        final GalaxyWidgets.Card card;
        final String slot;
        final LockPeer peer;
        final long sequence;
        LockResult result;
        LockResult.Reading before;
        boolean sawLoading;
        long changedAt;
        long deadline;

        LockOperation(GalaxyWidgets.Card card, String slot, LockPeer peer, long sequence,
                      LockResult result, LockResult.Reading before) {
            this.card = card;
            this.slot = slot;
            this.peer = peer;
            this.sequence = sequence;
            this.result = result;
            this.before = before;
        }
    }

    private final GarageApp app;
    private final Handler main;
    final ConfirmationCoordinator confirmations;
    private final LegacyLynkConfirmation legacyLynk;
    private final Map<RequestKey, Receipt> receipts = new LinkedHashMap<>();
    private final ControlDispatches<PendingControl> inFlight = new ControlDispatches<>();
    private final Map<LockPeer, LockOperation> wearLockResults = new LinkedHashMap<>();
    private final Runnable lockTimeout = () -> finishLock(LockResult.Stage.UNKNOWN);
    private LockOperation activeLock;
    private LockOperation phoneLockResult;
    private LockOperation latestLockResult;
    private long lockSequence;
    private boolean confirmationVisible;
    private int handledConfirmation = AppWidgetManager.INVALID_APPWIDGET_ID;

    ActionRouter(GarageApp app, SharedPreferences prefs, Handler main) {
        this.app = app;
        this.main = main;
        confirmations = new ConfirmationCoordinator(app, prefs, main);
        legacyLynk = new LegacyLynkConfirmation(app);
    }

    void revoke() {
        finishLock(LockResult.Stage.UNKNOWN);
        confirmations.clearWearable();
        confirmations.clearMiHome();
        confirmations.clearOppoPage();
        legacyLynk.revoke();
    }

    void onMiHomeDisabled() {
        confirmations.clearMiHome();
        legacyLynk.revoke();
    }

    void onBrandChanged() {
        main.removeCallbacks(lockTimeout);
        activeLock = null;
        latestLockResult = null;
        phoneLockResult = null;
        wearLockResults.clear();
        for (PendingControl pending : inFlight.snapshot()) main.removeCallbacks(pending.timeout);
        inFlight.clear();
        receipts.clear();
        handledConfirmation = AppWidgetManager.INVALID_APPWIDGET_ID;
        updateConfirmationNotice();
    }

    void onWidgetChange(int id) {
        if (app.brand == BrandConfig.LYNKCO) confirmations.clearWearable();
        ConfirmationCoordinator.VoiceConfirmation pending = confirmations.currentMiHome();
        if (pending != null && !voiceTargetMatches(pending, control(pending.action()))) {
            confirmations.clearMiHome();
            app.reportMiHomeControl(pending.title(), ControlStage.BLOCKED, "车控按钮已变化，确认已取消");
        }
        boolean confirming = app.widgets.hasOfficialConfirmation(id);
        if (handledConfirmation == id && !confirming) {
            handledConfirmation = AppWidgetManager.INVALID_APPWIDGET_ID;
        }
        observeLockResult(id, confirming);
        if (confirming) {
            for (PendingControl flight : confirmationCandidates(id)) {
                if (!flight.sharedConfirmation) finishControlObservation(flight, false);
            }
        } else {
            List<PendingControl> flights = inFlight.snapshot();
            if (!flights.isEmpty()) {
                Map<CarAction, BrandAdapter.Control> current = app.activeBrand().resolve();
                for (PendingControl flight : flights) {
                    Dispatch sent = flight.dispatch;
                    if (sent.cardId() == id && !isTrackedLock(flight)
                            && targetChanged(current.get(sent.action()), sent)) {
                        finishControlObservation(flight, true);
                    }
                }
            }
        }
        updateConfirmationNotice();
    }

    private List<PendingControl> confirmationCandidates(int cardId) {
        List<PendingControl> flights = new ArrayList<>();
        for (PendingControl flight : inFlight.snapshot()) {
            if (flight.dispatch.cardId() == cardId) flights.add(flight);
        }
        // A card-level prompt does not identify a command when several commands overlap.
        if (flights.size() > 1) {
            for (PendingControl flight : flights) flight.sharedConfirmation = true;
        }
        return flights;
    }

    static VoiceRoute classifyVoice(VoiceAdapter.Proposal proposal, BrandConfig brand) {
        if (proposal.source() == null || !brand.namespace.equals(proposal.namespace())) return VoiceRoute.REJECTED;
        boolean hasControl = proposal.action() != null || proposal.toggle() != null || proposal.direction() != null;
        if (proposal.kind() == VoiceAdapter.Kind.TEST && !hasControl) return VoiceRoute.TEST;
        if (proposal.source() == ModuleRegistry.Voice.OPPO) {
            return proposal.kind() == VoiceAdapter.Kind.OPEN_CONFIRMATION && !hasControl
                    ? VoiceRoute.CONFIRMATION_PAGE : VoiceRoute.REJECTED;
        }
        return proposal.source() == ModuleRegistry.Voice.MI_HOME && proposal.kind() == VoiceAdapter.Kind.CONTROL && hasControl
                ? VoiceRoute.LEGACY_MI_HOME_CONTROL : VoiceRoute.REJECTED;
    }

    void onVoiceProposal(VoiceIngress.Accepted accepted) {
        VoiceAdapter.Proposal proposal = accepted.proposal();
        if (!app.voiceEnabled(proposal.source())) return;
        VoiceRoute route = classifyVoice(proposal, app.activeBrand().config());
        if (route == VoiceRoute.REJECTED) return;
        boolean miHome = proposal.source() == ModuleRegistry.Voice.MI_HOME;
        String source = miHome ? "米家" : "小布";
        Log.i(TAG, "event=voice_notification_received id=" + accepted.id() + " source=" + proposal.source()
                + " kind=" + proposal.kind() + " field=" + proposal.matchedField());
        app.appendEvent(source + "通知已接收", "已匹配「" + proposal.label() + "」 · " + proposal.matchedField(), false);
        switch (route) {
            case TEST -> app.recordVoiceTest(proposal);
            case CONFIRMATION_PAGE -> {
                confirmations.requestOppoPage(accepted.id(), proposal.postedAt());
                app.changed();
            }
            case LEGACY_MI_HOME_CONTROL -> routeMiHome(accepted.id(), proposal);
            case REJECTED -> { }
        }
    }

    private void routeMiHome(String id, VoiceAdapter.Proposal proposal) {
        LynkConfirmation toggle = proposal.toggle();
        CarAction action;
        BrandAdapter.Control control;
        if (toggle != null) {
            String function = toggle.label.substring("切换".length());
            Map.Entry<CarAction, BrandAdapter.Control> selected = null;
            for (var entry : app.activeBrand().resolve().entrySet()) {
                BrandAdapter.Target target = entry.getValue().target();
                if (target == null || !matchesLynkToggle(target, toggle)) continue;
                if (selected != null) {
                    app.reportMiHomeControl(proposal.label(), ControlStage.BLOCKED,
                            "官方卡片有多个" + function + "按钮，请在穿戴端选择");
                    return;
                }
                selected = entry;
            }
            if (selected == null) {
                String notice = liveControlNotice(controlPause(), false);
                app.reportMiHomeControl(proposal.label(), ControlStage.BLOCKED,
                        notice.isEmpty() ? "未识别到可用的领克" + function + "按钮" : notice);
                return;
            }
            action = selected.getKey();
            control = selected.getValue();
        } else {
            action = proposal.action();
            control = control(action);
        }
        String blocked = voiceBlockedReason(action, control);
        if (blocked.isEmpty()) {
            if (toggle != null && !app.widgets.hasValidReading(control.target().cardId())) {
                blocked = "当前卡片状态不可读，请先刷新领克车况";
            } else if (toggle == null) {
                blocked = proposal.directionBlock(control.target().direction());
            }
        }
        if (confirmations.currentMiHome() != null && confirmations.pendingMiHome() == null) confirmations.clearMiHome();
        DispatchResult result;
        if (!blocked.isEmpty()) {
            result = new DispatchResult("blocked", blocked);
        } else if (confirmations.pendingMiHome() != null) {
            result = new DispatchResult("blocked", "已有语音指令等待手机确认");
        } else if (confirmations.confirmationSettings(action, control.target()).voice()) {
            confirmations.requestMiHome(id, action, control.target(), proposal.label(), toggle);
            result = new DispatchResult("confirm", "请在手机确认米家语音操作");
        } else {
            result = dispatchControl(new AuthorizedTarget(LegacyEntry.MI_HOME, null, action, control.target(),
                    toggle, proposal.label()));
        }
        Log.i(TAG, "event=dispatch_result id=" + id + " type=voice action=" + action.id
                + " result=" + result.state());
        reportMiHomeResult(proposal.label(), result);
    }

    private void reportMiHomeResult(String title, DispatchResult result) {
        switch (result.state()) {
            case "dispatched" -> app.reportMiHomeControl(title, ControlStage.DISPATCHED, "");
            case "confirm" -> app.reportMiHomeControl(title, ControlStage.CONFIRM, result.note());
            case "blocked" -> app.reportMiHomeControl(title, ControlStage.BLOCKED, result.note());
            default -> app.reportMiHomeControl(title, ControlStage.UNKNOWN, "请到" + app.brand.appName + " App 查看");
        }
    }

    boolean hasVoiceCommand(CarAction action, BrandAdapter.Target target) {
        for (MiHomeVoice.Command command : MiHomeVoice.commands(app.brand.namespace)) {
            if (command == MiHomeVoice.Command.TEST) continue;
            LynkConfirmation toggle = MiHomeVoice.toggle(command);
            if (toggle == null ? action == MiHomeVoice.action(app.brand.namespace, command) : matchesLynkToggle(target, toggle)) {
                return true;
            }
        }
        return false;
    }

    private static boolean voiceTargetMatches(ConfirmationCoordinator.VoiceConfirmation pending, BrandAdapter.Control control) {
        return control != null && control.target() != null && pending.targetKey().equals(control.target().key());
    }

    void respondToVoiceConfirmation(ConfirmationCoordinator.VoiceConfirmation pending, boolean accept) {
        if (!pending.equals(confirmations.pendingMiHome())) {
            app.setResult("米家语音确认已失效，请重新触发");
            return;
        }
        confirmations.clearMiHome();
        if (!accept) {
            app.reportMiHomeControl(pending.title(), ControlStage.CANCELLED, "");
            return;
        }
        BrandAdapter.Control control = control(pending.action());
        String blocked = voiceBlockedReason(pending.action(), control);
        if (!app.voiceEnabled() || pending.brand() != app.brand.brand || !voiceTargetMatches(pending, control)) blocked = "车控授权或按钮已变化";
        else if (pending.toggle() != null && !app.widgets.hasValidReading(control.target().cardId())) {
            blocked = "当前卡片状态不可读，请先刷新领克车况";
        }
        DispatchResult result = blocked.isEmpty()
                ? dispatchControl(new AuthorizedTarget(LegacyEntry.MI_HOME, null, pending.action(), control.target(),
                        pending.toggle(), pending.title()))
                : new DispatchResult("blocked", blocked);
        Log.i(TAG, "event=dispatch_result id=" + pending.id() + " type=voice_confirmation action="
                + pending.action().id + " result=" + result.state());
        reportMiHomeResult(pending.title(), result);
    }

    private static boolean matchesLynkToggle(BrandAdapter.Target target, LynkConfirmation toggle) {
        return switch (toggle) {
            case WINDOW_TOGGLE -> target.isLynkWindow();
            case LOCK_TOGGLE -> target.isLynkLock();
            case TRUNK_TOGGLE -> target.isLynkTrunk();
            default -> false;
        };
    }

    private static boolean legacyWear(WearTransport.Session session) {
        return session.transport() == ModuleRegistry.Wear.VELA || session.transport() == ModuleRegistry.Wear.SPP;
    }

    void prepare(WearTransport.Session session, BandMessage request) {
        if (!legacyWear(session) || !app.link.isCurrent(session)) return;
        if (request.brand().isEmpty() && app.brand.recognizedIconsOnly()) {
            app.reply(session, request, "blocked", "请更新穿戴端后使用" + app.brand.name + "车控");
            return;
        }
        if (!request.brand().isEmpty() && !app.brand.brand.name().equals(request.brand())) {
            app.reply(session, request, "blocked", "车辆品牌已切换，请核对车况后重新选择");
            return;
        }
        BrandAdapter.Control control = control(request.action());
        if (replyIfControlPending(session, request, control)) return;
        String blocked = wearBlockedReason(control);
        if (!blocked.isEmpty()) {
            if (request.action() == CarAction.LOCK) {
                app.appendEvent("车锁准备被拦截", blocked + " · 车辆状态「" + app.widgets.read().motion() + "」", true);
            }
            app.reply(session, request, "blocked", blocked);
            return;
        }
        BrandAdapter.Target target = control.target();
        if (app.brand != BrandConfig.LYNKCO && request.direction() == null && target.direction() == ControlDirection.CLOSE) {
            app.reply(session, request, "blocked", "请更新手环端后使用「" + target.title() + "」");
            return;
        }
        if (request.direction() != null && request.direction() != target.direction()) {
            app.reply(session, request, "blocked", "按钮状态已变化，请重新选择");
            return;
        }
        String token = confirmations.prepare(session, request.action(), target);
        LynkConfirmation known = lynkConfirmation(target);
        String title = known == null ? target.title() : "领克 · " + known.label;
        boolean confirmationRequired = confirmations.confirmationSettings(request.action(), target).wearable();
        app.send(session, request.id(), () -> BandMessage.reply(request.id(), "confirm", title)
                .put("token", token).put("action", request.action().id)
                .put("confirmationRequired", confirmationRequired));
    }

    void execute(WearTransport.Session session, BandMessage request) {
        if (!legacyWear(session) || !app.link.isCurrent(session)) return;
        Receipt previous = receipts.get(receiptKey(session, request));
        if (previous != null) {
            if (previous.request().equals(request)) {
                Log.i(TAG, "event=receipt_replayed" + requestFields(request) + " result=" + previous.state());
                app.reply(session, request, previous.state(), previous.note());
            } else {
                dispatchReply(session, request, "blocked", "请求已失效，请重新选择");
            }
            return;
        }
        BrandAdapter.Control control = control(request.action());
        if (replyIfControlPending(session, request, control)) return;
        String blocked = wearBlockedReason(control);
        BrandAdapter.Target target = blocked.isEmpty() ? control.target() : null;
        String key = target == null ? "" : target.key();
        boolean confirmed = confirmations.consume(session, request.action(), request.token(), key);
        if (!blocked.isEmpty()) {
            dispatchReply(session, request, "blocked", blocked);
            return;
        }
        if (!confirmed) {
            dispatchReply(session, request, "blocked", "确认已失效或按钮已变化，请重新选择");
            return;
        }
        LynkConfirmation expected = lynkConfirmation(target);
        DispatchResult result = dispatchControl(new AuthorizedTarget(LegacyEntry.WEAR, session, request.action(),
                target, expected, null), request.id());
        LockOperation lock = wearLockResults.get(LockPeer.of(session));
        if (lock != latestLockResult || lock == null || !request.id().equals(lock.result.id())
                || !("dispatched".equals(result.state()) || "unknown".equals(result.state()))) lock = null;
        String note = result.note();
        if (lock == null && "dispatched".equals(result.state())) {
            String command = target.title();
            if (target.brand() == BrandConfig.Brand.LYNKCO) {
                String label = expected == null ? target.lynkShortLabel() : expected.label;
                if (!label.isEmpty()) command = label;
            }
            note = "已发送「" + command + "」";
        }
        receipt(session, request, result.state(), note, lock);
    }

    GalaxyWidgets.PhoneLockCheck checkGalaxyPhoneLock() {
        if (!canUseGalaxyPhoneKey()) {
            return new GalaxyWidgets.PhoneLockCheck(null, "请解锁手机并打开蓝牙钥匙试用页");
        }
        String blocked = liveControlNotice(controlPause(CarAction.LOCK.id, true), false);
        if (!blocked.isEmpty()) return new GalaxyWidgets.PhoneLockCheck(null, blocked);
        return app.widgets.checkGalaxyPhoneLock(System.currentTimeMillis());
    }

    String executeGalaxyPhoneLock(BrandAdapter.Target reviewed) {
        GalaxyWidgets.PhoneLockCheck check = checkGalaxyPhoneLock();
        String note;
        if (check.target() == null) {
            note = check.reason();
        } else if (!reviewed.equals(check.target())) {
            note = "官方卡片已变化，请重新核对按钮和车辆";
        } else {
            DispatchResult result = dispatchControl(new AuthorizedTarget(LegacyEntry.PHONE_KEY, null,
                    CarAction.LOCK, reviewed, null, null));
            if ("dispatched".equals(result.state()) || "unknown".equals(result.state())) return result.note();
            note = result.note();
        }
        app.setResult("蓝牙钥匙 · " + reviewed.title() + " · " + note);
        return note;
    }

    private boolean canUseGalaxyPhoneKey() {
        KeyguardManager keyguard = app.getSystemService(KeyguardManager.class);
        return app.brand == BrandConfig.GALAXY && app.widgets != null && app.phoneVisible()
                && keyguard != null && !keyguard.isKeyguardLocked();
    }

    ProximityLockCheck checkGalaxyProximityLock(GalaxyProximity.Binding selected, ControlDirection direction) {
        GalaxyProximity proximity = app.loadedCarKey();
        if (proximity == null || !proximity.running() || !proximity.enabled(direction)
                || !proximity.matchesAuthorizedCard(selected)) {
            return new ProximityLockCheck("自动车锁授权或当前卡片已变化");
        }
        String blocked = liveControlNotice(controlPause(CarAction.LOCK.id, true), false);
        if (!blocked.isEmpty()) return new ProximityLockCheck(blocked);
        if (confirmations.pendingMiHome() != null) {
            return new ProximityLockCheck("已有语音车控在等待确认");
        }
        long now = System.currentTimeMillis();
        GalaxyKeyNotifications.Button notice = proximity.prefersNotification()
                ? app.galaxyKeyNotifications.button(direction) : null;
        if (notice != null && proximity.hasUniqueConnectedVehicle(selected) && proximity.matchesCardSignature(selected)) {
            if (app.widgets.galaxyShowsNotParked(now)) {
                return new ProximityLockCheck("官方车况显示车辆未驻车");
            }
            return new ProximityLockCheck(null, notice, "", false);
        }
        GalaxyWidgets.PhoneLockCheck evidence = app.widgets.checkGalaxyPhoneLock(now);
        if (evidence.target() != null && !proximity.matchesCardSignature(selected)) {
            return new ProximityLockCheck("车辆图或官方 App 版本已变化，请重新核对绑定");
        }
        return new ProximityLockCheck(evidence.target(), null, evidence.reason(), evidence.needsRefresh());
    }

    DispatchResult executeGalaxyProximityLock(GalaxyProximity.Binding selected, ControlDirection direction,
                                              BooleanSupplier stillConnected, BooleanSupplier stillInRange) {
        GalaxyProximity proximity = app.loadedCarKey();
        if (proximity == null || !stillConnected.getAsBoolean()) {
            return new DispatchResult("blocked", "系统未能复核已绑定车机的蓝牙连接");
        }
        ProximityLockCheck check = checkGalaxyProximityLock(selected, direction);
        if (!check.ready()) return new DispatchResult("blocked", check.reason());
        BrandAdapter.Target target = check.widget();
        if (target != null && target.direction() != direction) {
            return new DispatchResult("satisfied", direction == ControlDirection.LOCK ? "卡片当前已锁" : "卡片当前已解锁");
        }
        if (!stillInRange.getAsBoolean()) return new DispatchResult("blocked", "蓝牙距离证据已变化或过期");
        if (check.notice() != null) return dispatchGalaxyKeyNotification(selected, direction, check.notice());
        return dispatchControl(new AuthorizedTarget(LegacyEntry.PROXIMITY, null, CarAction.LOCK, target, null, null));
    }

    private DispatchResult dispatchGalaxyKeyNotification(GalaxyProximity.Binding selected, ControlDirection direction,
                                                         GalaxyKeyNotifications.Button button) {
        finishLock(LockResult.Stage.UNKNOWN);
        try {
            if (!button.send()) return new DispatchResult("unknown", "官方通知按钮未确认交付，请核对实车");
        } catch (PendingIntent.CanceledException canceled) {
            return new DispatchResult("blocked", "官方通知按钮已失效，等待下一次有效接近或离开");
        } catch (RuntimeException unavailable) {
            return new DispatchResult("unknown", "官方通知交付结果未知，请核对实车");
        }
        Dispatch dispatch = new Dispatch(selected.cardId(), CarAction.LOCK, "", "", null, null, null, LegacyEntry.PROXIMITY);
        observeControl(dispatch, CarAction.LOCK.id, true, true);
        confirmations.clearWearable();
        confirmations.clearMiHome();
        String action = direction == ControlDirection.UNLOCK ? "解锁" : "上锁";
        return new DispatchResult("dispatched", "已通过官方通知派发" + action + "，请核对实车锁态");
    }

    private DispatchResult dispatchControl(AuthorizedTarget authorized) {
        return dispatchControl(authorized, null);
    }

    private DispatchResult dispatchControl(AuthorizedTarget authorized, String requestId) {
        boolean fromVoice = authorized.entry() == LegacyEntry.MI_HOME;
        GalaxyProximity proximity = app.loadedCarKey();
        boolean sourceReady = switch (authorized.entry()) {
            case MI_HOME -> app.miHomeReady();
            case WEAR -> app.hasService() && app.link.isCurrent(authorized.session());
            case PHONE_KEY -> canUseGalaxyPhoneKey();
            case PROXIMITY -> proximity != null && proximity.running() && proximity.enabled(authorized.target().direction());
        };
        BrandAdapter.Target target = authorized.target();
        CarAction action = authorized.action();
        if (!sourceReady || !app.isArmed() || target.brand() != app.brand.brand) {
            return new DispatchResult("blocked", "车控授权或连接已变化");
        }
        boolean exclusive = authorized.entry() == LegacyEntry.PHONE_KEY || authorized.entry() == LegacyEntry.PROXIMITY
                || lynkRequiresExclusive(target, authorized.expected());
        String function = ControlDispatches.function(action, target, "");
        ControlPause pause = controlPause(function, exclusive);
        if (pause != ControlPause.NONE) return new DispatchResult(pause.status, pause.message.replace("银河", app.brand.name));
        if (action == CarAction.LOCK) {
            if (proximity != null && authorized.entry() != LegacyEntry.PROXIMITY) {
                proximity.onOtherLockAction();
            }
            app.appendEvent("准备" + target.title(), "车辆状态「" + app.widgets.read().motion()
                    + "」 · 锁态「" + target.lockState() + "」", false);
        }
        LegacyLynkConfirmation.Attempt attempt = app.brand == BrandConfig.LYNKCO
                ? legacyLynk.prepare(target, authorized.expected(), fromVoice, authorized.session()) : null;
        VoiceObservation voice = fromVoice
                ? new VoiceObservation(authorized.voiceTitle(), app.widgets.read().updatedAt()) : null;
        ControlDirection phoneLock = switch (authorized.entry()) {
            case PHONE_KEY, PROXIMITY -> target.direction();
            default -> null;
        };
        Dispatch dispatch = new Dispatch(target.cardId(), action, target.slot(), target.key(), attempt, voice,
                phoneLock, authorized.entry());
        boolean lockFunction = CarAction.LOCK.id.equals(function);
        LockOperation lock = lockFunction ? prepareLockResult(authorized, requestId) : null;
        try {
            if (!app.widgets.clickAuthorizedControl(action, target)) {
                return new DispatchResult("blocked", "官方按钮当前不可点击");
            }
        } catch (RuntimeException unavailable) {
            if (lockFunction) finishLock(LockResult.Stage.UNKNOWN);
            if (!exclusive) observeControl(dispatch, function, false, false);
            if (lock != null) return publishLock(lock, "unknown", LockResult.Stage.UNKNOWN);
            return new DispatchResult("unknown", "转交结果未知，请到" + app.brand.appName + " App 查看");
        }
        if (lockFunction) finishLock(LockResult.Stage.UNKNOWN);
        observeControl(dispatch, function, exclusive, true, lock == null ? CONTROL_WAIT_MS : LOCK_READBACK_MS);
        confirmations.clearWearable();
        confirmations.clearMiHome();
        if (lock != null) return publishLock(lock, "dispatched", LockResult.Stage.SENT);
        String note = authorized.entry() != LegacyEntry.PROXIMITY ? DISPATCHED
                : "已点按官方小组件，等待锁态回读";
        return new DispatchResult("dispatched", note);
    }

    private void observeControl(Dispatch dispatch, String function, boolean exclusive, boolean clicked) {
        observeControl(dispatch, function, exclusive, clicked, CONTROL_WAIT_MS);
    }

    private void observeControl(Dispatch dispatch, String function, boolean exclusive, boolean clicked, long waitMs) {
        PendingControl pending = new PendingControl(dispatch, function, exclusive, clicked);
        inFlight.add(function, pending, exclusive);
        main.postDelayed(pending.timeout, waitMs);
    }

    private boolean isTrackedLock(PendingControl pending) {
        return activeLock != null && pending.dispatch.cardId() == activeLock.card.id
                && pending.dispatch.slot().equals(activeLock.slot) && CarAction.LOCK.id.equals(pending.function);
    }

    private LockOperation prepareLockResult(AuthorizedTarget authorized, String requestId) {
        if (authorized.entry() != LegacyEntry.PHONE_KEY && authorized.entry() != LegacyEntry.WEAR) return null;
        BrandAdapter.Target target = authorized.target();
        GalaxyWidgets.Card card = app.widgets.primary();
        if (card == null || card.id != target.cardId()) return null;
        ControlDirection direction = CarAction.LOCK.acceptsDirection(target.direction()) ? target.direction() : null;
        LockPeer peer = authorized.session() == null ? null : LockPeer.of(authorized.session());
        String id = requestId == null ? UUID.randomUUID().toString() : requestId;
        return new LockOperation(card, target.slot(), peer, ++lockSequence,
                new LockResult(id, direction, LockResult.Stage.SENT), app.widgets.lockReading(card, target.slot()));
    }

    private DispatchResult publishLock(LockOperation lock, String state, LockResult.Stage stage) {
        latestLockResult = lock;
        if (lock.peer == null) phoneLockResult = lock;
        else {
            wearLockResults.remove(lock.peer);
            wearLockResults.put(lock.peer, lock);
            if (wearLockResults.size() > 24) wearLockResults.remove(wearLockResults.keySet().iterator().next());
        }
        if (stage == LockResult.Stage.SENT) {
            activeLock = lock;
            waitForLock(lock, LOCK_READBACK_MS);
        }
        updateLock(lock, stage);
        return new DispatchResult(state, lock.result.text());
    }

    private void waitForLock(LockOperation lock, long duration) {
        lock.deadline = SystemClock.elapsedRealtime() + duration;
        main.removeCallbacks(lockTimeout);
        main.postDelayed(lockTimeout, duration);
    }

    private void updateLock(LockOperation lock, LockResult.Stage stage) {
        lock.result = new LockResult(lock.result.id(), lock.result.direction(), stage);
        lock.changedAt = SystemClock.elapsedRealtime();
        app.appendEvent("车锁操作", lock.result.text(), stage == LockResult.Stage.UNKNOWN);
        app.changed();
    }

    private void finishLock(LockResult.Stage stage) {
        LockOperation lock = activeLock;
        if (lock == null) return;
        activeLock = null;
        main.removeCallbacks(lockTimeout);
        updateLock(lock, stage);
    }

    private void observeLockResult(int cardId, boolean confirming) {
        LockOperation lock = activeLock;
        if (lock == null) return;
        if (!app.isArmed() || lock.card != app.widgets.primary() || cardId == AppWidgetManager.INVALID_APPWIDGET_ID
                || SystemClock.elapsedRealtime() >= lock.deadline) {
            finishLock(LockResult.Stage.UNKNOWN);
            return;
        }
        if (lock.card.id != cardId || app.widgets.revision(lock.card) <= lock.before.revision()) return;
        if (confirming) {
            if (handledConfirmation == cardId || lock.result.stage() == LockResult.Stage.PHONE_CONFIRM) return;
            List<PendingControl> candidates = confirmationCandidates(cardId);
            if (candidates.size() == 1 && !candidates.get(0).sharedConfirmation && isTrackedLock(candidates.get(0))) {
                waitForLock(lock, LOCK_CONFIRM_MS);
                updateLock(lock, LockResult.Stage.PHONE_CONFIRM);
            } else {
                finishLock(LockResult.Stage.UNKNOWN);
            }
            return;
        }
        if (lock.result.stage() == LockResult.Stage.PHONE_CONFIRM) {
            finishLock(LockResult.Stage.UNKNOWN);
            return;
        }
        LockResult.Reading reading = app.widgets.lockReading(lock.card, lock.slot);
        if (reading.loading()) lock.sawLoading = true;
        else if (LockResult.verifies(lock.result.direction(), lock.before, reading, lock.sawLoading)) {
            finishLock(LockResult.Stage.VERIFIED);
        }
    }

    private void lockConfirmationHandled(int cardId, boolean accepted) {
        LockOperation lock = activeLock;
        if (lock == null || lock.card.id != cardId || lock.result.stage() != LockResult.Stage.PHONE_CONFIRM) return;
        if (SystemClock.elapsedRealtime() >= lock.deadline) {
            finishLock(LockResult.Stage.UNKNOWN);
        } else if (!accepted) {
            finishLock(LockResult.Stage.CANCELLED);
        } else {
            LockResult.Reading current = app.widgets.lockReading(lock.card, lock.slot);
            lock.before = new LockResult.Reading(current.revision(),
                    Math.max(current.updatedAt(), lock.before.updatedAt()), false, lock.before.nextAction());
            lock.sawLoading = false;
            waitForLock(lock, LOCK_READBACK_MS);
            updateLock(lock, LockResult.Stage.SENT);
        }
    }

    String latestLockResultText() {
        return latestLockResult == null || latestLockResult.card != app.widgets.primary()
                ? "" : latestLockResult.result.text();
    }

    LockResult lockResultFor(WearTransport.Session session, BandMessage request) {
        if (!request.lockResult()) return null;
        if ("execute".equals(request.type())) {
            Receipt receipt = receipts.get(receiptKey(session, request));
            return receipt != null && receipt.request().equals(request) && receipt.lock() != null
                    ? receipt.lock().result : null;
        }
        LockOperation lock = wearLockResults.get(LockPeer.of(session));
        if (phoneLockResult != null && (lock == null || phoneLockResult.sequence > lock.sequence)) lock = phoneLockResult;
        return lock != null && lock.card == app.widgets.primary()
                && SystemClock.elapsedRealtime() - lock.changedAt <= LOCK_RESULT_VISIBLE_MS ? lock.result : null;
    }

    private LynkConfirmation lynkConfirmation(BrandAdapter.Target target) {
        if (app.brand != BrandConfig.LYNKCO || !app.widgets.hasValidReading(target.cardId())) return null;
        LynkConfirmation marked = LynkConfirmation.forMark(target.lockState(), target.direction());
        if (marked == null) {
            if (target.isLynkWindow()) return LynkConfirmation.WINDOW_TOGGLE;
            if (target.isLynkLock()) return LynkConfirmation.LOCK_TOGGLE;
            if (target.isLynkTrunk()) return LynkConfirmation.TRUNK_TOGGLE;
        }
        return marked;
    }

    private boolean replyIfControlPending(WearTransport.Session session, BandMessage request, BrandAdapter.Control control) {
        ControlPause pause = manualControlPause(request.action(), control);
        if (pause == ControlPause.NONE) return false;
        String note = pause.message.replace("银河", app.brand.name);
        if ("execute".equals(request.type())) dispatchReply(session, request, pause.status, note);
        else app.reply(session, request, pause.status, note);
        return true;
    }

    void finishControlObservation() {
        if (activeLock != null && activeLock.peer != null) finishLock(LockResult.Stage.UNKNOWN);
        for (PendingControl pending : inFlight.snapshot()) finishControlObservation(pending, false);
    }

    private void finishControlObservation(PendingControl pending, boolean widgetUpdated) {
        Dispatch finished = pending.dispatch;
        boolean confirming = app.widgets.hasOfficialConfirmation(finished.cardId());
        if (confirming) confirmationCandidates(finished.cardId());
        if (!inFlight.remove(pending.function, pending)) return;
        main.removeCallbacks(pending.timeout);
        VoiceObservation voice = pending.clicked ? finished.voice() : null;
        if (confirming) {
            if (pending.sharedConfirmation) {
                updateConfirmationNotice();
                app.changed();
                return;
            }
            if (app.brand == BrandConfig.LYNKCO) {
                String fallback = legacyLynk.submit(finished.cardId(), handledConfirmation, finished.lynkAttempt());
                if (fallback.isEmpty()) {
                    handledConfirmation = finished.cardId();
                    lockConfirmationHandled(finished.cardId(), true);
                    updateConfirmationNotice();
                    String note = "已提交领克官方确认，等待车况回传";
                    if (voice == null) app.setResult(note);
                    else app.reportMiHomeControl(voice.title(), ControlStage.DISPATCHED, note);
                    return;
                }
                app.appendEvent("领克仍需手机确认", fallback, true);
            }
            String note = ControlPause.PHONE_CONFIRM.message.replace("银河", app.brand.name);
            if (voice == null) app.setResult(note);
            else app.reportMiHomeControl(voice.title(), ControlStage.CONFIRM, note);
        } else if (voice != null && (pending.exclusive || widgetUpdated)
                && app.widgets.hasValidReading(finished.cardId())
                && app.widgets.read().updatedAt() > voice.previousReadingAt()) {
            app.reportMiHomeControl(voice.title(), ControlStage.READ_BACK, "官方卡片返回新车况");
        } else if (finished.entry() == LegacyEntry.PROXIMITY && finished.phoneLockDirection() != null && app.isArmed()) {
            BrandAdapter.Target observed = app.widgets.checkGalaxyPhoneLock(System.currentTimeMillis()).target();
            if (observed != null && observed.cardId() == finished.cardId() && observed.slot().equals(finished.slot())
                    && observed.direction() != finished.phoneLockDirection()) {
                app.setResult("银河自动车锁 · 官方卡片回读"
                        + (observed.direction() == ControlDirection.UNLOCK ? "已锁" : "已解锁"));
            } else {
                app.changed();
            }
        } else {
            app.changed();
        }
    }

    private static RequestKey receiptKey(WearTransport.Session session, BandMessage request) {
        return new RequestKey(session.transport(), session.node(), request.id());
    }

    private static boolean targetChanged(BrandAdapter.Control updated, Dispatch dispatched) {
        if (updated == null || !updated.ready()) return false;
        BrandAdapter.Target target = updated.target();
        return target.cardId() == dispatched.cardId() && target.slot().equals(dispatched.slot())
                && !target.key().equals(dispatched.targetKey());
    }

    private void receipt(WearTransport.Session session, BandMessage request, String state, String note, LockOperation lock) {
        receipts.put(receiptKey(session, request), new Receipt(request, state, note, lock));
        if (receipts.size() > 24) receipts.remove(receipts.keySet().iterator().next());
        if (lock == null) app.setResult(note);
        dispatchReply(session, request, state, note);
    }

    private void dispatchReply(WearTransport.Session session, BandMessage request, String state, String note) {
        String result = "phone_confirm".equals(state) ? "blocked" : state;
        Log.i(TAG, "event=dispatch_result" + requestFields(request) + " result=" + result);
        app.reply(session, request, state, note);
    }

    static String requestFields(BandMessage request) {
        String action = request.action() == null ? "-" : request.action().id;
        return " id=" + request.id() + " type=" + request.type() + " action=" + action;
    }

    void respondOnPhone(GalaxyWidgets.Card card, WidgetTree.OfficialConfirmation shown, long revision, boolean accept) {
        WidgetTree.OfficialConfirmation current = app.widgets.officialConfirmation(card);
        if (current == null || app.widgets.revision(card) != revision || !current.equals(shown)) {
            app.setResult("官方确认已变化，请重新打开卡片核对");
            return;
        }
        if (handledConfirmation == card.id) {
            app.setResult("这次官方确认已处理");
            return;
        }
        try {
            boolean clicked = (accept ? current.accept() : current.cancel()).performClick();
            if (clicked) {
                handledConfirmation = card.id;
                lockConfirmationHandled(card.id, accept);
            }
            updateConfirmationNotice();
            app.setResult(clicked ? "已点击" + app.brand.name + "的" + (accept ? "确认" : "取消") : "官方确认按钮当前不可点击");
        } catch (RuntimeException unavailable) {
            if (activeLock != null && activeLock.card == card
                    && activeLock.result.stage() == LockResult.Stage.PHONE_CONFIRM) finishLock(LockResult.Stage.UNKNOWN);
            app.setResult("操作结果未知，请打开" + app.brand.appName + " App 查看");
        }
    }

    private void updateConfirmationNotice() {
        boolean visible = controlPause() == ControlPause.PHONE_CONFIRM;
        if (visible == confirmationVisible) return;
        confirmationVisible = visible;
        NotificationManager manager = app.getSystemService(NotificationManager.class);
        if (!visible) {
            manager.cancel(CONFIRM_NOTICE);
            return;
        }
        if (!manager.areNotificationsEnabled()) return;
        manager.createNotificationChannel(new NotificationChannel(CONFIRM_CHANNEL, "车控官方确认",
                NotificationManager.IMPORTANCE_DEFAULT));
        Intent open = new Intent(app, MainActivity.class).setAction(MainActivity.SHOW_CONFIRMATION)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openNotification = PendingIntent.getActivity(app, CONFIRM_NOTICE, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        manager.notify(CONFIRM_NOTICE, new Notification.Builder(app, CONFIRM_CHANNEL)
                .setSmallIcon(R.drawable.ic_garage)
                .setContentTitle(app.getString(R.string.app_name))
                .setContentText(ControlPause.PHONE_CONFIRM.message.replace("银河", app.brand.name))
                .setContentIntent(openNotification)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .build());
    }

    GalaxyWidgets.Card phoneConfirmationCard() {
        return app.widgets == null ? null : app.widgets.confirmationCard(handledConfirmation);
    }

    ControlPause controlPause() { return controlPause(null, true); }

    ControlPause wearControlPause() { return controlPause(null, false); }

    boolean wearFunctionPending(CarAction action, BrandAdapter.Control control) {
        ControlPause pause = manualControlPause(action, control);
        return pause == ControlPause.FUNCTION || pause == ControlPause.DISPATCH;
    }

    private ControlPause manualControlPause(CarAction action, BrandAdapter.Control control) {
        BrandAdapter.Target target = control == null ? null : control.target();
        boolean exclusive = target != null && target.brand() == BrandConfig.Brand.LYNKCO
                && lynkRequiresExclusive(target, lynkConfirmation(target));
        return controlPause(ControlDispatches.function(action, control), exclusive);
    }

    private static boolean lynkRequiresExclusive(BrandAdapter.Target target, LynkConfirmation expected) {
        // Preserve the single originating click for the established Lynk confirmation flow.
        return target.brand() == BrandConfig.Brand.LYNKCO && (expected != null || target.lynkCategory().isEmpty());
    }

    private ControlPause controlPause(String function, boolean exclusive) {
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        if (card != null && app.widgets.hasOfficialConfirmation(card.id)) {
            return card.id == handledConfirmation ? ControlPause.WIDGET_UPDATE : ControlPause.PHONE_CONFIRM;
        }
        return switch (inFlight.block(function, exclusive)) {
            case NONE -> activeLock != null && CarAction.LOCK.id.equals(function) ? ControlPause.FUNCTION : ControlPause.NONE;
            case FUNCTION -> ControlPause.FUNCTION;
            case ALL -> ControlPause.DISPATCH;
        };
    }

    String liveControlNotice(ControlPause pause, boolean requireWearService) {
        return ControlPolicy.liveControlNotice(
                pause == ControlPause.NONE ? "" : pause.message.replace("银河", app.brand.name),
                requireWearService,
                app.hasService(),
                app.isArmed());
    }

    private BrandAdapter.Control control(CarAction action) {
        return app.activeBrand().resolve().get(action);
    }

    private String wearBlockedReason(BrandAdapter.Control control) {
        if (control == null) return UNMAPPED.replace("银河", app.brand.name);
        String notice = liveControlNotice(ControlPause.NONE, true);
        return notice.isEmpty() ? control.blockedReason() : notice;
    }

    private String voiceBlockedReason(CarAction action, BrandAdapter.Control control) {
        String notice = liveControlNotice(manualControlPause(action, control), false);
        if (!notice.isEmpty()) return notice;
        return control == null ? UNMAPPED.replace("银河", app.brand.name) : control.blockedReason();
    }

    void refresh(GalaxyWidgets.RefreshResult result) {
        if (app.widgets == null) {
            result.accept("blocked", "请先选择车辆品牌");
            return;
        }
        if (inFlight.block(null, true) != ControlDispatches.Block.NONE) {
            result.accept("cached", ControlPause.DISPATCH.message);
            return;
        }
        app.widgets.refresh(result);
    }
}
