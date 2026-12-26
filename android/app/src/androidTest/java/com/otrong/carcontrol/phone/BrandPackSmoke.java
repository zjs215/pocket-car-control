package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.Instrumentation;
import android.view.View;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.RemoteViews;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;

/** Requires the signed trial pack and a system-authorized official widget on a test install. */
@SuppressLint("DiscouragedApi")
final class BrandPackSmoke {
    static String exercise(Instrumentation runner) throws Exception {
        var app = (GarageApp) runner.getTargetContext().getApplicationContext();
        if (app.brand.pack == null) throw new AssertionError("Select an external test pack first");
        try {
            return exerciseBoundCard(runner, app);
        } finally {
            // Instrumentation can exit before the asynchronous preference write completes.
            app.disarm();
            if (!app.getSharedPreferences("garage", android.content.Context.MODE_PRIVATE).edit().commit())
                throw new AssertionError("Could not persist test cleanup");
        }
    }

    private static String exerciseBoundCard(Instrumentation runner, GarageApp app) throws Exception {
        var pack = app.brand.pack;
        var host = app.widgets;
        host.setListening(true);
        var card = host.primary();
        if (pack == null || card == null || !host.probe()) throw new AssertionError("Bind the official widget first");

        var file = new java.io.File(app.getFilesDir(), "brand-packs/" + pack.id() + ".json");
        byte[] envelope = Files.readAllBytes(file.toPath());
        if (app.importBrandPack(new ByteArrayInputStream(envelope)) != app.brand)
            throw new AssertionError("Signed pack did not survive reload");
        var tampered = new JSONObject(new String(envelope, StandardCharsets.UTF_8)).put("payload", "e30=");
        try {
            app.importBrandPack(new ByteArrayInputStream(tampered.toString().getBytes(StandardCharsets.UTF_8)));
            throw new AssertionError("Accepted unsigned payload");
        } catch (IOException expected) {
            if (!new BrandPackStore(app).installed().contains(pack)) throw new AssertionError("Pack replaced");
        }

        if (pack.owner() != null) return exerciseOwner(app, pack, card, envelope);
        if (pack.controls() != null && pack.controls().isIconButtons())
            return exerciseIconButtons(app, pack, card);
        if (pack.controls() == null) {
            var updateFile = new java.io.File(app.getFilesDir(), "lixiang-v2.brandpack");
            try (var update = Files.newInputStream(updateFile.toPath())) {
                app.selectBrand(app.importBrandPack(update));
            }
            var upgraded = app.widgets.primary();
            if (upgraded == null || upgraded.id != card.id || app.isArmed() || app.brand.readOnly())
                throw new AssertionError("Upgrade lost binding or auto-authorized controls");
            return "PASS v1 to v2 upgrade preserved system widget ID " + upgraded.id + "\n" + exercise(runner);
        }

        var res = app.getPackageManager().getResourcesForApplication(pack.packageName());
        var views = new RemoteViews(pack.packageName(), res.getIdentifier(pack.layout(), "layout", pack.packageName()));
        java.util.function.ToIntFunction<String> node = name -> {
            int id = res.getIdentifier(name, "id", pack.packageName());
            if (id == 0) throw new AssertionError("Unknown widget field " + name);
            return id;
        };
        views.setViewVisibility(node.applyAsInt(pack.login()), View.GONE);
        views.setViewVisibility(node.applyAsInt("ll_widget_car"), View.VISIBLE);
        views.setTextViewText(node.applyAsInt(pack.vehicleName()), "试验车辆");
        views.setTextViewText(node.applyAsInt(pack.electric()), "123 km");
        if (!pack.fuel().isEmpty()) views.setTextViewText(node.applyAsInt(pack.fuel()), "456 km");
        views.setViewVisibility(node.applyAsInt(pack.battery()), View.VISIBLE);
        views.setTextViewText(node.applyAsInt(pack.battery()), "71%");
        views.setTextViewText(node.applyAsInt(pack.motion()), "驻车");
        var formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        var slot = pack.controls().slots().get(0);
        views.setViewVisibility(node.applyAsInt(slot.container()), View.VISIBLE);
        views.setViewVisibility(node.applyAsInt(slot.icon()), View.VISIBLE);
        String label = pack.controls().slotLabels().get(slot.container());
        views.setTextViewText(node.applyAsInt(label), "授权驾驶");
        int image = res.getIdentifier("ic_widget_control_remote_off", "mipmap", pack.packageName());
        if (image == 0) image = res.getIdentifier("ic_widget_control_remote_off", "drawable", pack.packageName());
        if (image == 0) throw new AssertionError("Missing official icon");
        views.setImageViewResource(node.applyAsInt(slot.icon()), image);
        views.setViewVisibility(node.applyAsInt(pack.controls().refresh()), View.VISIBLE);
        views.setTextViewText(node.applyAsInt(pack.motion()), "授权驾驶已关闭");
        views.setTextViewText(node.applyAsInt(pack.time()), LocalDateTime.now().minusSeconds(30).format(formatter));
        card.view.updateAppWidget(views);
        var reading = host.read();
        var clicks = new int[1];
        var refreshes = new int[1];
        var prompt = new String[]{pack.controls().prompt()};
        var bindClicks = new Runnable() {
            @Override public void run() {
                card.view.findViewById(node.applyAsInt(slot.container())).setOnClickListener(view -> {
                    clicks[0]++;
                    views.setTextViewText(node.applyAsInt(label), clicks[0] % 2 == 1 ? prompt[0] : "授权驾驶");
                    card.view.updateAppWidget(views);
                    run();
                });
                card.view.findViewById(node.applyAsInt(pack.controls().refresh())).setOnClickListener(view -> {
                    refreshes[0]++;
                });
            }
        };
        bindClicks.run();
        Runnable publishRefresh = () -> {
            bindClicks.run();
            views.setTextViewText(node.applyAsInt(pack.time()), LocalDateTime.now()
                    .minusSeconds(29 - refreshes[0]).format(formatter));
            card.view.updateAppWidget(views);
            bindClicks.run();
        };
        var control = host.resolve().get(CarAction.LI_REMOTE);
        if (!Integer.valueOf(123).equals(reading.electricKm()) || !Integer.valueOf(456).equals(reading.fuelKm())
                || !Integer.valueOf(71).equals(reading.electricPercent()) || control == null || !control.ready() || control.target().direction() != ControlDirection.OPEN) {
            throw new AssertionError("Unexpected phone status " + reading);
        }
        app.arm();
        if (app.actions.confirmations.strictRefreshEnabled())
            throw new AssertionError("External controls should default to seamless instant dispatch (strictRefresh=false)");
        app.actions.confirmations.setStrictRefreshEnabled(true);
        app.actions.confirmations.saveConfirmationSettings(List.of(
                new ConfirmationCoordinator.Change(CarAction.LI_REMOTE, control.target(),
                        new ConfirmationCoordinator.Settings(true, true, true))));
        app.setScreen(true, () -> {});
        var result = new String[1];
        app.actions.confirmExternalOnPhone(app.brand, CarAction.LI_REMOTE, control, () -> true, (state, note) -> result[0] = state);
        if (refreshes[0] != 1) throw new AssertionError("Phone did not refresh: " + result[0]);
        publishRefresh.run();
        if (clicks[0] != 1 || result[0] != null) throw new AssertionError("Phone did not wait for official prompt: " + result[0]);
        app.actions.onWidgetChange(card.id);
        app.actions.onWidgetChange(card.id);
        if (clicks[0] != 2 || !"dispatched".equals(result[0])) throw new AssertionError("Phone did not complete exactly once");

        var session = new WearTransport.Session(ModuleRegistry.Wear.SPP, "fixture", 8293);
        List<String> wearReplies = new java.util.ArrayList<>();
        app.link.attachSession(session, new FixtureTransport(wearReplies));
        app.setServiceRunning(true);
        app.setScreen(true, () -> {});
        try {
            var prepare = new BandMessage("fixture-prepare", "prepare", CarAction.LI_REMOTE, "", ControlDirection.OPEN,
                    "", -1, pack.id());
            var wrong = new BandMessage("fixture-wrong", "prepare", CarAction.LI_REMOTE, "", ControlDirection.CLOSE,
                    "", -1, pack.id());
            app.actions.prepare(session, wrong);
            publishRefresh.run();
            if (currentToken(app.actions, session) != null)
                throw new AssertionError("Issued confirmation for the wrong direction");
            app.actions.prepare(session, prepare);
            publishRefresh.run();
            String token = currentToken(app.actions, session);
            if (token == null) throw new AssertionError("Wear prepare did not issue confirmation");
            var execute = new BandMessage("fixture-execute", "execute", CarAction.LI_REMOTE, token, null);
            app.actions.execute(session, execute);
            app.actions.execute(session, execute);
            if (clicks[0] != 3) throw new AssertionError("Wear execute did not wait for official prompt");
            app.actions.onWidgetChange(card.id);
            app.actions.execute(session, execute);
            if (clicks[0] != 4) throw new AssertionError("Wear execute repeated or failed to confirm");
        } finally {
            app.setServiceRunning(false);
            app.setScreen(false, () -> {});
        }
        app.setVoiceEnabled(true);
        app.setVoiceListenerConnected(true);
        long now = System.currentTimeMillis();
        String code = app.brand.namespace + ":LI_REMOTE";
        var notice = new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "fixture-cancel", now, code, null, null);
        if (!app.onVoiceNotification(notice)) throw new AssertionError("Mi Home notification rejected");
        var pending = app.actions.confirmations.pendingMiHome();
        if (pending == null || clicks[0] != 4) throw new AssertionError("Mi Home must wait for confirmation");
        app.actions.respondToVoiceConfirmation(pending, false, () -> true);
        app.actions.respondToVoiceConfirmation(pending, true, () -> true);
        if (clicks[0] != 4 || app.actions.confirmations.pendingMiHome() != null)
            throw new AssertionError("Cancelled Mi Home request remained executable");
        var proposal = new MiHomeVoice().parse(app.brand, notice);
        app.actions.onVoiceProposal(new VoiceIngress.Accepted("fixture-accept", proposal));
        pending = app.actions.confirmations.pendingMiHome();
        if (pending == null || !pending.title().contains("授权驾驶")) throw new AssertionError("Mi Home confirmation absent");
        app.actions.respondToVoiceConfirmation(pending, true, () -> true);
        publishRefresh.run();
        if (clicks[0] != 5) throw new AssertionError("Mi Home failed to wait for the official prompt");
        app.actions.onWidgetChange(card.id);
        if (clicks[0] != 6) throw new AssertionError("Mi Home did not perform the second click");

        app.setOppoEnabled(true);
        var oppo = new OppoVoiceAdapter().parse(app.brand, new VoiceAdapter.Notice(OppoVoiceAdapter.PACKAGE,
                "fixture-oppo", System.currentTimeMillis(), app.brand.namespace + ":OPEN_CONFIRMATION", null, null));
        if (!app.actions.onVoiceProposal(new VoiceIngress.Accepted("fixture-oppo", oppo))
                || app.actions.confirmations.pendingOppoPage() == null || clicks[0] != 6)
            throw new AssertionError("OPPO should request a page without dispatching a control");
        app.actions.confirmations.acknowledgeOppoPage(app.actions.confirmations.pendingOppoPage());
        if (app.actions.confirmations.pendingOppoPage() != null) throw new AssertionError("OPPO page was replayable");

        int lockIcon = res.getIdentifier("ic_widget_lock", "mipmap", pack.packageName());
        if (lockIcon == 0) lockIcon = res.getIdentifier("ic_widget_lock", "drawable", pack.packageName());
        if (lockIcon == 0) throw new AssertionError("Missing official lock icon");
        views.setImageViewResource(node.applyAsInt(slot.icon()), lockIcon);
        views.setTextViewText(node.applyAsInt(label), "车锁");
        views.setTextViewText(node.applyAsInt(pack.motion()), "已锁车");
        card.view.updateAppWidget(views);
        bindClicks.run();
        if (QuickTiles.componentFor(app, CarAction.LOCK) == null) throw new AssertionError("Missing system tile");
        app.setQuickTilesEnabled(true);
        var tile = new QuickSettingsTilePolicy.Request(CarAction.LOCK, host.resolve().get(CarAction.LOCK).target(),
                android.os.SystemClock.elapsedRealtime());
        var direct = app.actions.executeQuickTileControl(CarAction.LOCK, tile);
        if (!"blocked".equals(direct.state()) || clicks[0] != 6) throw new AssertionError("Tile bypassed confirmation");
        result[0] = null;
        app.actions.confirmLiTile(app.brand, CarAction.LOCK, tile, (state, note) -> result[0] = state);
        publishRefresh.run();
        if (clicks[0] != 7 || result[0] != null) throw new AssertionError("Tile did not wait for the official prompt: " + result[0]);
        app.actions.onWidgetChange(card.id);
        if (clicks[0] != 8 || !"dispatched".equals(result[0])) throw new AssertionError("Tile did not complete exactly once");
        app.actions.confirmLiTile(app.brand, CarAction.LOCK, tile, (state, note) -> result[0] = state);
        if (clicks[0] != 8 || !"blocked".equals(result[0])) throw new AssertionError("Tile request was replayable");
        app.setQuickTilesEnabled(false);
        views.setImageViewResource(node.applyAsInt(slot.icon()), image);
        views.setTextViewText(node.applyAsInt(pack.motion()), "授权驾驶已关闭");
        views.setTextViewText(node.applyAsInt(label), "授权驾驶");
        card.view.updateAppWidget(views);
        app.setOppoEnabled(false);
        app.setVoiceEnabled(false);
        app.setServiceRunning(true);

        var reply = app.wireState(BandMessage.reply("fixture", "ready", ""), null);
        if (!pack.id().equals(reply.getString("brand")) || !pack.name().equals(reply.getString("brandName"))
                || !reply.getBoolean("brandControls") || reply.getJSONArray("mapped").length() == 0
                || reply.getJSONArray("available").length() == 0
                || !"li_remote".equals(reply.getJSONArray("mapped").getString(0))
                || !"li_remote".equals(reply.getJSONArray("available").getString(0))
                || reply.getJSONObject("vehicle").getInt("electricPercent") != 71)
            throw new AssertionError(reply + " resolved=" + host.resolve());

        views.setViewVisibility(node.applyAsInt(pack.login()), View.VISIBLE);
        views.setTextViewText(node.applyAsInt(pack.vehicleName()), "");
        card.view.updateAppWidget(views);
        if (!VehicleStatus.EMPTY.equals(host.read())) throw new AssertionError("Guest retained previous reading");
        app.setServiceRunning(false);
        app.setScreen(false, () -> {});
        app.disarm();
        return "PASS signature, official layout, phone and wear two-click controls, direction and replay protection, guest invalidation\nPASS Mi Home confirmation and cancel, OPPO page-only proposal, tile confirmation and replay protection\nWIRE="
                + Base64.getEncoder().encodeToString(reply.toString().getBytes(StandardCharsets.UTF_8));
    }
    private static String exerciseIconButtons(GarageApp app, BrandPack pack, GalaxyWidgets.Card card) throws Exception {
        var res = app.getPackageManager().getResourcesForApplication(pack.packageName());
        var views = new RemoteViews(pack.packageName(), res.getIdentifier(pack.layout(), "layout", pack.packageName()));
        java.util.function.ToIntFunction<String> node = name -> {
            int id = res.getIdentifier(name, "id", pack.packageName());
            if (id == 0) throw new AssertionError("Unknown widget field " + name);
            return id;
        };
        var controls = pack.controls();
        var slots = controls.slots();
        boolean isGwm = "GWM".equals(pack.id());
        boolean isNio = "NIO".equals(pack.id()) || "ONVO".equals(pack.id());
        boolean isLeapmotor = "LEAPMOTOR".equals(pack.id());
        boolean isVoyah = "VOYAH".equals(pack.id());
        boolean isByd = "BYD".equals(pack.id());
        boolean directionalClimate = isGwm || isNio || isLeapmotor || isVoyah || isByd;
        CarAction firstAction = (isLeapmotor || isByd) ? CarAction.UNLOCK : CarAction.LOCK;
        CarAction secondAction = isNio ? CarAction.TRUNK : isVoyah ? CarAction.WINDOW_OPEN : (isLeapmotor || isByd) ? CarAction.LOCK : CarAction.UNLOCK;
        CarAction climateAction = directionalClimate ? CarAction.CLIMATE : CarAction.CLIMATE_TOGGLE;
        ControlDirection climateDir = directionalClimate ? ControlDirection.OPEN : null;
        CarAction fourthAction = isLeapmotor ? CarAction.TRUNK : CarAction.FIND;
        var actionIds = List.of(firstAction.id, secondAction.id, climateAction.id, fourthAction.id);
        var actionValues = List.of(firstAction, secondAction, climateAction, fourthAction);
        var titles = isNio ? List.of("上锁车门", "开启尾门", "开启空调", "寻车")
                : isVoyah ? List.of("上锁车门", "开启车窗", "开启空调", "寻车")
                : isLeapmotor ? List.of("解锁", "闭锁", "开启空调", "开启尾门")
                : isByd ? List.of("解锁", "闭锁", "开启空调", "寻车")
                : isGwm ? List.of("闭锁", "解锁", "开启空调", "寻车")
                : List.of("闭锁", "解锁", "空调", "寻车/鸣笛");
        var iconNames = isNio
                ? List.of("rb_aw_icon_lock_open_36", "rb_aw_icon_trunk_close_36", "rb_aw_icon_air_conditioner_close_36", "rb_aw_icon_find_car_close_36")
                : isVoyah
                ? List.of("car_clock_s", "car_windos_n", "icon_widget_air_conditioner_new", "car_search_n")
                : isLeapmotor
                ? List.of("lpcar_widgets_unlock_gray", "lpcar_widgets_lock_gray", "lpcar_widgets_aircondition_gray", "lpcar_widgets_trunk_gray")
                : isByd
                ? List.of("widget_open_door", "widget_close_door", "widget_open_air", "widget_bb")
                : isGwm
                ? List.of("widget_ic_control_lock", "widget_ic_control_unlock", "widget_ic_control_air", "widget_ic_control_search_car")
                : List.of("widget_icon_lock", "widget_icon_unlock", "widget_icon_air", "widget_icon_find_car");
        String refreshLoadingView = isNio ? "loading_bar" : isVoyah ? "car_lock_progress_bar" : isLeapmotor ? "tvWidgetBigTime" : isByd ? "img_refresh" : isGwm ? "appwidget_loading" : "widget_anim_refresh";
        if (slots.size() != 4 || controls.actionLabels().size() < 4)
            throw new AssertionError("Unexpected icon button pack " + controls.slots().size());
        views.setViewVisibility(node.applyAsInt(pack.login()), View.GONE);
        for (String noCarView : pack.noCars()) views.setViewVisibility(node.applyAsInt(noCarView), View.GONE);
        if (res.getIdentifier("layout_distance2", "id", pack.packageName()) != 0)
            views.setViewVisibility(node.applyAsInt("layout_distance2"), View.VISIBLE);
        if (res.getIdentifier("layout_no_car", "id", pack.packageName()) != 0)
            views.setViewVisibility(node.applyAsInt("layout_no_car"), View.GONE);
        if (res.getIdentifier("appwidget_complete_mode_layout", "id", pack.packageName()) != 0)
            views.setViewVisibility(node.applyAsInt("appwidget_complete_mode_layout"), View.VISIBLE);
        views.setViewVisibility(node.applyAsInt(controls.vehicleContainer()), View.VISIBLE);
        for (String field : new String[]{pack.vehicleName(), pack.total(), pack.totalUnit(), pack.totalLabel(),
                pack.electric(), pack.fuel(), pack.motion(), pack.time()}) {
            if (field != null && !field.isEmpty()) views.setViewVisibility(node.applyAsInt(field), View.VISIBLE);
        }
        if (!pack.vehicleName().isEmpty()) views.setTextViewText(node.applyAsInt(pack.vehicleName()), "试验车辆");
        if (!pack.total().isEmpty()) views.setTextViewText(node.applyAsInt(pack.total()), "575");
        if (!pack.totalUnit().isEmpty()) views.setTextViewText(node.applyAsInt(pack.totalUnit()), "km");
        if (!pack.totalLabel().isEmpty()) views.setTextViewText(node.applyAsInt(pack.totalLabel()), "可续航");
        if (!pack.electric().isEmpty()) views.setTextViewText(node.applyAsInt(pack.electric()), "119");
        if (!pack.fuel().isEmpty()) views.setTextViewText(node.applyAsInt(pack.fuel()), isByd ? "80%" : "456 km");
        if (!pack.battery().isEmpty()) {
            views.setViewVisibility(node.applyAsInt(pack.battery()), View.VISIBLE);
            views.setTextViewText(node.applyAsInt(pack.battery()), "71%");
        }
        if (!pack.electricBars().isEmpty()) {
            String bar = pack.electricBars().get(pack.electricBars().size() - 1);
            views.setViewVisibility(node.applyAsInt(bar), View.VISIBLE);
            views.setProgressBar(node.applyAsInt(bar), 100, 71, false);
        }
        views.setTextViewText(node.applyAsInt(pack.motion()), "驻车");
        if (pack.charge() != null && !pack.charge().isEmpty()) {
            views.setViewVisibility(node.applyAsInt(pack.charge()), View.VISIBLE);
            views.setTextViewText(node.applyAsInt(pack.charge()), "车门已锁");
        }
        views.setTextViewText(node.applyAsInt(pack.time()),
                LocalDateTime.now().format(DateTimeFormatter.ofPattern(isGwm ? "MM-dd HH:mm" : "HH:mm", Locale.ROOT)));
        views.setViewVisibility(node.applyAsInt(controls.refresh()), View.VISIBLE);
        for (String loading : controls.loading()) {
            if (isNio && "loading_bar".equals(loading)) {
                views.setViewVisibility(node.applyAsInt(loading), View.VISIBLE);
                views.setProgressBar(node.applyAsInt(loading), 0, 0, false);
            } else if (!loading.equals(pack.time())) {
                views.setViewVisibility(node.applyAsInt(loading), View.GONE);
            }
        }
        for (int i = 0; i < slots.size(); i++) {
            var slot = slots.get(i);
            views.setViewVisibility(node.applyAsInt(slot.container()), View.VISIBLE);
            boolean useActiveSlot = isNio && i == 0 && !slot.activeIcon().isEmpty();
            String targetIconView = useActiveSlot ? slot.activeIcon() : slot.icon();
            if (!slot.activeIcon().isEmpty()) {
                views.setViewVisibility(node.applyAsInt(slot.activeIcon()), useActiveSlot ? View.VISIBLE : View.GONE);
            }
            views.setViewVisibility(node.applyAsInt(slot.icon()), useActiveSlot ? View.GONE : View.VISIBLE);
            if (!slot.progress().isEmpty() && res.getIdentifier(slot.progress(), "id", pack.packageName()) != 0)
                views.setViewVisibility(node.applyAsInt(slot.progress()), View.GONE);
            int drawable = res.getIdentifier(iconNames.get(i), "drawable", pack.packageName());
            if (drawable == 0) drawable = res.getIdentifier(iconNames.get(i), "mipmap", pack.packageName());
            if (drawable == 0) throw new AssertionError("Missing official icon " + iconNames.get(i));
            views.setImageViewResource(node.applyAsInt(targetIconView), drawable);
        }
        card.view.updateAppWidget(views);
        var clicks = new int[1];
        var refreshes = new int[1];
        var clicked = new String[]{"none"};
        Runnable bindClicks = () -> {
            for (int i = 0; i < slots.size(); i++) {
                int target = (i == 0 && !isNio) ? node.applyAsInt(slots.get(i).icon())
                        : node.applyAsInt(slots.get(i).container());
                String actionId = actionIds.get(i);
                card.view.findViewById(target).setOnClickListener(view -> {
                    clicks[0]++;
                    clicked[0] = actionId;
                });
            }
            card.view.findViewById(node.applyAsInt(controls.refresh())).setOnClickListener(view -> refreshes[0]++);
        };
        bindClicks.run();
        var reading = app.widgets.read();
        boolean validMileage = pack.electric().isEmpty() ? Integer.valueOf(575).equals(reading.totalKm()) : Integer.valueOf(119).equals(reading.electricKm());
        boolean validFuel = pack.fuel().isEmpty() || (isByd ? Integer.valueOf(80).equals(reading.fuelPercent()) : Integer.valueOf(456).equals(reading.fuelKm()));
        if (!validMileage || !validFuel
                || !Integer.valueOf(71).equals(reading.electricPercent()) || reading.updatedAt() == 0
                || (!pack.vehicleName().isEmpty() && !"试验车辆".equals(app.widgets.liVehicle())))
            throw new AssertionError("Unexpected phone status " + reading);
        Runnable update = () -> {
            bindClicks.run();
            card.view.updateAppWidget(views);
            bindClicks.run();
        };
        var resolved = app.widgets.resolve();
        if (resolved.size() != 4) throw new AssertionError("Expected four buttons " + resolved);
        for (int i = 0; i < actionValues.size(); i++) {
            var control = resolved.get(actionValues.get(i));
            var expectedDirection = (actionValues.get(i) == CarAction.LOCK) ? ControlDirection.LOCK
                    : (actionValues.get(i) == CarAction.WINDOW_OPEN) ? ControlDirection.OPEN : (i == 2 ? climateDir : null);
            String expectedLockState = ((isNio || isVoyah) && i == 0) ? WidgetTree.UNLOCKED : "";
            if (control == null || !control.ready() || control.target() == null
                    || !titles.get(i).equals(control.target().title())
                    || control.target().direction() != expectedDirection
                    || !expectedLockState.equals(control.target().lockState()))
                throw new AssertionError("Unexpected button " + actionIds.get(i) + ": " + control);
        }
        int airDis = res.getIdentifier("widget_icon_air_dis", "drawable", pack.packageName());
        int air = res.getIdentifier(iconNames.get(2), "drawable", pack.packageName());
        if (airDis != 0) {
            views.setImageViewResource(node.applyAsInt(slots.get(2).icon()), airDis);
            update.run();
            if (app.widgets.resolve().get(climateAction) != null)
                throw new AssertionError("Disabled air icon remained clickable");
            views.setImageViewResource(node.applyAsInt(slots.get(2).icon()), air);
            update.run();
        }
        if (isGwm && !slots.get(2).progress().isEmpty()
                && res.getIdentifier(slots.get(2).progress(), "id", pack.packageName()) != 0) {
            views.setViewVisibility(node.applyAsInt(slots.get(2).progress()), View.VISIBLE);
            update.run();
            if (app.widgets.resolve().get(climateAction) != null)
                throw new AssertionError("Unlearned status badge slot remained clickable");
            views.setViewVisibility(node.applyAsInt(slots.get(2).progress()), View.GONE);
            update.run();
        }
        app.arm();
        if (app.actions.confirmations.strictRefreshEnabled())
            throw new AssertionError("Icon-button packs should default to seamless instant dispatch (strictRefresh=false)");
        var defaultReply = app.wireState(BandMessage.reply("fixture-default", "ready", ""), null);
        if (defaultReply.getBoolean("refreshBeforePrepare"))
            throw new AssertionError("Default wireState should report refreshBeforePrepare=false");
        app.actions.confirmations.setStrictRefreshEnabled(true);
        var visible = GarageApp.class.getDeclaredField("screenVisible");
        visible.setAccessible(true);
        visible.setBoolean(app, true);
        var result = new String[1];
        clicks[0] = 0;
        clicked[0] = "none";
        refreshes[0] = 0;
        var phoneControl = app.widgets.resolve().get(secondAction);
        if (phoneControl == null || !phoneControl.ready()) throw new AssertionError("Second slot unavailable");
        app.actions.confirmExternalOnPhone(app.brand, secondAction, phoneControl, () -> true, (state, note) -> result[0] = state);
        if (refreshes[0] != 1) throw new AssertionError("Phone did not click refresh: " + result[0]);
        if (result[0] != null) throw new AssertionError("Phone completed before refresh: " + result[0]);
        views.setViewVisibility(node.applyAsInt(refreshLoadingView), View.VISIBLE);
        if (isNio) views.setProgressBar(node.applyAsInt(refreshLoadingView), 0, 0, true);
        else if (isLeapmotor) views.setTextViewText(node.applyAsInt(refreshLoadingView), "正在刷新");
        update.run();
        if (result[0] != null) throw new AssertionError("Phone completed while loading: " + result[0]);
        if (isNio) views.setProgressBar(node.applyAsInt(refreshLoadingView), 0, 0, false);
        else if (isLeapmotor) views.setTextViewText(node.applyAsInt(refreshLoadingView), "刚刚更新");
        else views.setViewVisibility(node.applyAsInt(refreshLoadingView), View.GONE);
        update.run();
        if (clicks[0] != 1 || !secondAction.id.equals(clicked[0]) || !"dispatched".equals(result[0]))
            throw new AssertionError("Phone did not dispatch once after loading: " + result[0]
                    + " clicks=" + clicks[0] + " action=" + clicked[0]);
        app.actions.finishControlObservation();

        var session = new WearTransport.Session(ModuleRegistry.Wear.SPP, "fixture", 8293);
        var service = GarageApp.class.getDeclaredField("serviceRunning");
        service.setAccessible(true);
        service.setBoolean(app, true);
        var devicesField = WearLink.class.getDeclaredField("sessions");
        devicesField.setAccessible(true);
        @SuppressWarnings("unchecked")
        var devices = (java.util.Map<Object, WearTransport.Session>) devicesField.get(app.link);
        var deviceConstructor = Class.forName(WearLink.class.getName() + "$Device")
                .getDeclaredConstructor(ModuleRegistry.Wear.class, String.class);
        deviceConstructor.setAccessible(true);
        Object device = deviceConstructor.newInstance(session.transport(), session.node());
        devices.put(device, session);
        try {
            java.util.function.Consumer<BandMessage> sendPrepare = request -> {
                int beforeRefreshes = refreshes[0];
                app.actions.prepare(session, request);
                if (refreshes[0] != beforeRefreshes + 1)
                    throw new AssertionError("Wear prepare did not click refresh: " + request.brand());
                views.setViewVisibility(node.applyAsInt(refreshLoadingView), View.VISIBLE);
                if (isNio) views.setProgressBar(node.applyAsInt(refreshLoadingView), 0, 0, true);
                else if (isLeapmotor) views.setTextViewText(node.applyAsInt(refreshLoadingView), "正在刷新");
                update.run();
                if (isNio) views.setProgressBar(node.applyAsInt(refreshLoadingView), 0, 0, false);
                else if (isLeapmotor) views.setTextViewText(node.applyAsInt(refreshLoadingView), "刚刚更新");
                else views.setViewVisibility(node.applyAsInt(refreshLoadingView), View.GONE);
                update.run();
            };
            sendPrepare.accept(new BandMessage("fixture-wrong", "prepare", CarAction.LOCK,
                    "", ControlDirection.UNLOCK, "", -1, pack.id()));
            if (currentToken(app.actions, session) != null)
                throw new AssertionError("Issued confirmation for the wrong lock direction");
            sendPrepare.accept(new BandMessage("fixture-lock-prepare", "prepare", CarAction.LOCK,
                    "", ControlDirection.LOCK, "", -1, pack.id()));
            String lockToken = currentToken(app.actions, session);
            if (lockToken == null) throw new AssertionError("Wear prepare did not issue lock confirmation");
            clicks[0] = 0;
            clicked[0] = "none";
            var executeLock = new BandMessage("fixture-lock-execute", "execute", CarAction.LOCK, lockToken, null);
            app.actions.execute(session, executeLock);
            if (clicks[0] != 1 || !"lock".equals(clicked[0]))
                throw new AssertionError("Wear lock did not dispatch once: " + clicks[0] + " " + clicked[0]);
            app.actions.execute(session, new BandMessage("fixture-lock-replay", "execute", CarAction.LOCK, lockToken, null));
            if (clicks[0] != 1) throw new AssertionError("Wear lock token was replayable");
            int beforeRetry = refreshes[0];
            for (var action : isNio ? new CarAction[]{CarAction.LOCK} : new CarAction[]{CarAction.LOCK, CarAction.UNLOCK}) {
                if (!app.actions.wearFunctionPending(action, app.widgets.resolve().get(action)))
                    throw new AssertionError("Missing lock observation for " + action);
                app.actions.prepare(session, new BandMessage("retry-" + action.id, "prepare", action,
                        "", action == CarAction.LOCK ? ControlDirection.LOCK : null, "", -1, pack.id()));
                if (refreshes[0] != beforeRetry || clicks[0] != 1 || currentToken(app.actions, session) != null)
                    throw new AssertionError("New request bypassed lock observation: " + action);
            }
            app.actions.finishControlObservation();

            sendPrepare.accept(new BandMessage("fixture-climate-prepare", "prepare",
                    climateAction, "", climateDir, "", -1, pack.id()));
            String climateToken = currentToken(app.actions, session);
            if (climateToken == null) throw new AssertionError("Wear prepare did not issue climate confirmation");
            String climateKey = app.widgets.resolve().get(climateAction).target().key();
            views.setTextViewText(node.applyAsInt(pack.motion()), "驻车已锁");
            update.run();
            String changedKey = app.widgets.resolve().get(climateAction).target().key();
            if (climateKey.equals(changedKey))
                throw new AssertionError("Climate target did not change after motion edit: field=" + pack.motion()
                        + " key=" + climateKey);
            clicks[0] = 0;
            clicked[0] = "none";
            app.actions.execute(session, new BandMessage("fixture-climate-stale", "execute",
                    climateAction, climateToken, null));
            if (clicks[0] != 0) throw new AssertionError("Stale climate token clicked after card change");
            sendPrepare.accept(new BandMessage("fixture-climate-prepare-2", "prepare",
                    climateAction, "", climateDir, "", -1, pack.id()));
            climateToken = currentToken(app.actions, session);
            if (climateToken == null) throw new AssertionError("Wear prepare did not renew climate confirmation");
            app.actions.execute(session, new BandMessage("fixture-climate-execute", "execute",
                    climateAction, climateToken, null));
            if (clicks[0] != 1 || !climateAction.id.equals(clicked[0]))
                throw new AssertionError("Wear climate did not dispatch once: " + clicks[0] + " " + clicked[0]);
            app.actions.finishControlObservation();
        } finally {
            devices.remove(device);
        }
        var withState = GarageApp.class.getDeclaredMethod("wireState", JSONObject.class, Boolean.class);
        withState.setAccessible(true);
        var reply = (JSONObject) withState.invoke(app, BandMessage.reply("fixture", "ready", ""), null);
        if (!pack.id().equals(reply.getString("brand")) || !reply.getBoolean("brandControls")
                || !reply.getBoolean("refreshBeforePrepare")
                || reply.getJSONArray("mapped").length() != 4 || reply.getJSONArray("available").length() != 4
                || reply.getJSONObject("vehicle").getInt("electricPercent") != 71
                || (pack.electric().isEmpty()
                        ? reply.getJSONObject("vehicle").getInt("totalKm") != 575
                        : reply.getJSONObject("vehicle").getInt("electricKm") != 119)
                || reply.getJSONObject("controlDirections").length() != (isVoyah ? 3 : directionalClimate ? 2 : 1)
                || !"lock".equals(reply.getJSONObject("controlDirections").getString("lock")))
            throw new AssertionError(reply);
        views.setViewVisibility(node.applyAsInt(pack.login()), View.VISIBLE);
        views.setViewVisibility(node.applyAsInt(controls.vehicleContainer()), View.GONE);
        if (!pack.vehicleName().isEmpty()) views.setTextViewText(node.applyAsInt(pack.vehicleName()), "");
        update.run();
        if (!VehicleStatus.EMPTY.equals(app.widgets.read())) throw new AssertionError("Guest retained previous reading");
        service.setBoolean(app, false);
        visible.setBoolean(app, false);
        app.disarm();
        return "PASS " + pack.id() + " icon_buttons layout, range, percent, four one-tap buttons, disabled icon skip, guest reset\n"
                + "PASS phone refresh loading and same-minute completion, wearable token direction/replay/stale target checks\n"
                + "WIRE=" + Base64.getEncoder().encodeToString(reply.toString().getBytes(StandardCharsets.UTF_8));
    }


    private static String exerciseOwner(GarageApp app, BrandPack pack, GalaxyWidgets.Card card, byte[] installedEnvelope)
            throws Exception {
        var res = app.getPackageManager().getResourcesForApplication(pack.packageName());
        ToIntFunction<String> id = name -> {
            int value = res.getIdentifier(name, "id", pack.packageName());
            if (value == 0) throw new AssertionError("Unknown widget field " + name);
            return value;
        };
        var formatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT);
        var slots = pack.ownerButtons().slots();
        Map<String, List<String>> iconNames = ownerIconNames(installedEnvelope, pack);
        var expectedActions = Arrays.asList(CarAction.LOCK, CarAction.CLIMATE, CarAction.FIND, CarAction.WINDOW_TOGGLE);
        int[] clicks = new int[1];
        Set<CarAction> clickTargets = new HashSet<>();
        java.time.LocalTime ownerTime = java.time.LocalTime.now().minusSeconds(90);
        Map<String, CarAction> slotActions = Map.of(
                slots.get(0).container(), CarAction.LOCK,
                slots.get(1).container(), CarAction.CLIMATE,
                slots.get(2).container(), CarAction.FIND,
                slots.get(3).container(), CarAction.WINDOW_TOGGLE);
        var views = new RemoteViews(pack.packageName(),
                res.getIdentifier(pack.layout(), "layout", pack.packageName()));

        views.setViewVisibility(id.applyAsInt(pack.login()), View.GONE);
        views.setViewVisibility(id.applyAsInt(pack.owner().panel()), View.VISIBLE);
        views.setViewVisibility(id.applyAsInt(pack.owner().loading()), View.GONE);
        views.setTextViewText(id.applyAsInt(pack.electric()), "119");
        views.setTextViewText(id.applyAsInt(pack.owner().electricUnit()), "km");
        views.setTextViewText(id.applyAsInt(pack.fuel()), "129");
        views.setTextViewText(id.applyAsInt(pack.owner().fuelUnit()), "km");
        views.setViewVisibility(id.applyAsInt("pbWidgetBattery"), View.VISIBLE);
        views.setViewVisibility(id.applyAsInt("pbWidgetBatteryLow"), View.GONE);
        views.setViewVisibility(id.applyAsInt("pbWidgetBatteryV2G"), View.GONE);
        views.setProgressBar(id.applyAsInt("pbWidgetBattery"), 100, 64, false);
        setOwnerIcon(views, id, res, pack, slots.get(0).icon(), iconNames.get("locked").get(0));
        setOwnerIcon(views, id, res, pack, slots.get(1).icon(), iconNames.get("climateOff").get(0));
        setOwnerIcon(views, id, res, pack, slots.get(2).icon(), iconNames.get("find").get(0));
        setOwnerIcon(views, id, res, pack, slots.get(3).icon(), iconNames.get("windowToggle").get(0));
        views.setTextViewText(id.applyAsInt(pack.time()), ownerTime.format(formatter));
        card.view.updateAppWidget(views);
        bindOwnerClicks(card, id, slots, slotActions, clicks, clickTargets);
        var reading = app.widgets.read();
        var controls = app.widgets.resolve();
        if (!Integer.valueOf(119).equals(reading.electricKm()) || !Integer.valueOf(129).equals(reading.fuelKm())
                || !Integer.valueOf(64).equals(reading.electricPercent())
                || !controls.keySet().containsAll(expectedActions)
                || controls.get(CarAction.LOCK).target().direction() != ControlDirection.UNLOCK
                || controls.get(CarAction.CLIMATE).target().direction() != ControlDirection.OPEN)
            throw new AssertionError("Owner controls were unavailable " + controls);

        app.arm();
        var result = new String[1];
        bindOwnerClicks(card, id, slots, slotActions, clicks, clickTargets);
        app.actions.confirmExternalOnPhone(app.brand, CarAction.WINDOW_TOGGLE,
                controls.get(CarAction.WINDOW_TOGGLE), () -> true, (state, note) -> result[0] = state);
        if (clicks[0] != 1 || !"dispatched".equals(result[0]) || !clickTargets.contains(CarAction.WINDOW_TOGGLE))
            throw new AssertionError("Phone control clicked " + clicks[0] + " state " + result[0]);
        setOwnerIcon(views, id, res, pack, slots.get(3).icon(), iconNames.get("windowToggle").get(1));
        ownerTime = publishOwnerRefresh(views, card, id.applyAsInt(pack.time()), ownerTime);
        bindOwnerClicks(card, id, slots, slotActions, clicks, clickTargets);
        app.actions.onWidgetChange(card.id);
        Thread.sleep(500L);
        var afterPhoneControl = app.widgets.resolve();

        var session = new WearTransport.Session(ModuleRegistry.Wear.SPP, "fixture", 8293);
        List<String> wearReplies = new java.util.ArrayList<>();
        app.link.attachSession(session, new FixtureTransport(wearReplies));
        app.setServiceRunning(true);
        JSONObject reply;
        try {
            ownerTime = publishOwnerRefresh(views, card, id.applyAsInt(pack.time()), ownerTime);
            var afterRepublish = app.widgets.resolve();
            var wrong = new BandMessage("fixture-wrong", "prepare", CarAction.LOCK, "", ControlDirection.LOCK,
                    "", -1, pack.id());
            app.actions.prepare(session, wrong);
            if (currentToken(app.actions, session) != null)
                throw new AssertionError("Wrong lock direction issued a confirmation");
            ownerTime = publishOwnerRefresh(views, card, id.applyAsInt(pack.time()), ownerTime);

            BrandAdapter.Control prepared = null;
            for (int attempt = 0; attempt < 20; attempt++) {
                prepared = app.widgets.resolve().get(CarAction.WINDOW_TOGGLE);
                if (prepared != null) break;
                Thread.sleep(100L);
            }
            if (prepared == null) throw new AssertionError("Wear prepare lost the official window control: reading="
                    + app.widgets.read() + " controls=" + app.widgets.resolve());
            var prepare = new BandMessage("fixture-prepare", "prepare", CarAction.WINDOW_TOGGLE, "",
                    null,
                    "", -1, pack.id());
            var targetBeforePrepare = app.widgets.resolve().get(CarAction.WINDOW_TOGGLE).target();
            app.actions.prepare(session, prepare);
            String token = currentToken(app.actions, session);
            if (token == null) throw new AssertionError("Wear prepare did not issue confirmation; current="
                    + app.link.isCurrent(session) + " service=" + app.hasService() + " direction="
                    + targetBeforePrepare.direction() + " controls="
                    + app.widgets.resolve() + " afterPhone="
                    + afterPhoneControl.keySet() + " afterRepublish=" + afterRepublish.keySet()
                    + " pause=" + app.actions.wearControlPause() + " brand=" + app.brand.id);
            ownerTime = publishOwnerRefresh(views, card, id.applyAsInt(pack.time()), ownerTime);
            app.actions.execute(session, new BandMessage("fixture-stale", "execute",
                    CarAction.WINDOW_TOGGLE, token, null));
            if (clicks[0] != 1) throw new AssertionError("Stale card generation executed the old token");
            setOwnerIcon(views, id, res, pack, slots.get(3).icon(), iconNames.get("windowToggle").get(0));
            ownerTime = publishOwnerRefresh(views, card, id.applyAsInt(pack.time()), ownerTime);
            bindOwnerClicks(card, id, slots, slotActions, clicks, clickTargets);
            app.actions.onWidgetChange(card.id);
            app.actions.prepare(session, prepare);
            token = currentToken(app.actions, session);
            if (token == null) throw new AssertionError("Wear prepare did not issue a current token; current="
                    + app.link.isCurrent(session) + " service=" + app.hasService()
                    + " control=" + app.widgets.resolve().get(CarAction.WINDOW_TOGGLE)
                    + " pause=" + app.actions.wearControlPause());

            app.actions.cancel(session, token);
            app.actions.execute(session, new BandMessage("fixture-cancel-execute", "execute",
                    CarAction.WINDOW_TOGGLE, token, null));
            if (clicks[0] != 1) throw new AssertionError("Cancelled wear confirmation remained executable");

            ownerTime = publishOwnerRefresh(views, card, id.applyAsInt(pack.time()), ownerTime);
            bindOwnerClicks(card, id, slots, slotActions, clicks, clickTargets);
            app.actions.onWidgetChange(card.id);
            app.actions.prepare(session, prepare);
            token = currentToken(app.actions, session);
            if (token == null) throw new AssertionError("Wear prepare after cancel failed; control="
                    + app.widgets.resolve().get(CarAction.WINDOW_TOGGLE)
                    + " pause=" + app.actions.wearControlPause());
            reply = app.wireState(BandMessage.reply("fixture", "ready", ""), null);
            var execute = new BandMessage("fixture-execute", "execute", CarAction.WINDOW_TOGGLE, token, null);
            app.actions.execute(session, execute);
            if (clicks[0] != 2 || !clickTargets.contains(CarAction.WINDOW_TOGGLE))
                throw new AssertionError("Wear did not click exactly once: clicks=" + clicks[0]
                        + " targets=" + clickTargets + " dispatches=" + app.actions.recentDispatches()
                        + " replies=" + wearReplies + " events=" + app.uiEvents());
            app.actions.execute(session, execute);
            if (clicks[0] != 2) throw new AssertionError("Wear replayed a spent token");
        } finally {
            app.setServiceRunning(false);
            app.setScreen(false, () -> {});
        }

        var mapped = reply.getJSONArray("mapped");
        if (!pack.id().equals(reply.getString("brand")) || !reply.getBoolean("brandControls") || mapped.length() != 4
                || reply.getJSONArray("available").length() != 4
                || reply.getJSONObject("vehicle").getInt("electricPercent") != 64)
            throw new AssertionError(reply);

        views.setViewVisibility(id.applyAsInt(pack.owner().loading()), View.VISIBLE);
        card.view.updateAppWidget(views);
        if (!app.widgets.resolve().isEmpty()) throw new AssertionError("Loading retained controls");
        views.setViewVisibility(id.applyAsInt(pack.owner().loading()), View.GONE);

        var second = slots.get(2).icon();
        setOwnerIcon(views, id, res, pack, second, iconNames.get("windowToggle").get(0));
        card.view.updateAppWidget(views);
        if (!app.widgets.resolve().isEmpty()) throw new AssertionError("Duplicate action retained controls");
        setOwnerIcon(views, id, res, pack, second, iconNames.get("find").get(0));
        bindOwnerClicks(card, id, slots, slotActions, clicks, clickTargets);

        views.setViewVisibility(id.applyAsInt(pack.login()), View.VISIBLE);
        views.setViewVisibility(id.applyAsInt(pack.owner().panel()), View.GONE);
        card.view.updateAppWidget(views);
        if (!VehicleStatus.EMPTY.equals(app.widgets.read())) throw new AssertionError("Guest retained status");

        views.setViewVisibility(id.applyAsInt(pack.login()), View.GONE);
        views.setViewVisibility(id.applyAsInt(pack.owner().panel()), View.VISIBLE);
        setOwnerIcon(views, id, res, pack, slots.get(0).icon(), iconNames.get("locked").get(0));
        setOwnerIcon(views, id, res, pack, slots.get(1).icon(), iconNames.get("climateOff").get(0));
        setOwnerIcon(views, id, res, pack, slots.get(2).icon(), iconNames.get("find").get(0));
        setOwnerIcon(views, id, res, pack, slots.get(3).icon(), iconNames.get("windowToggle").get(0));
        bindOwnerClicks(card, id, slots, slotActions, clicks, clickTargets);
        ownerTime = publishOwnerRefresh(views, card, id.applyAsInt(pack.time()), ownerTime);
        if (app.widgets.resolve().isEmpty()) throw new AssertionError("Cleanup lost the owner controls");

        for (String prefix : java.util.List.of("night_", "follow_system_")) {
            var themeViews = new RemoteViews(pack.packageName(),
                    res.getIdentifier(prefix + pack.layout(), "layout", pack.packageName()));
            themeViews.setViewVisibility(id.applyAsInt(pack.login()), View.GONE);
            themeViews.setViewVisibility(id.applyAsInt(pack.owner().panel()), View.VISIBLE);
            themeViews.setViewVisibility(id.applyAsInt(pack.owner().loading()), View.GONE);
            themeViews.setTextViewText(id.applyAsInt(pack.electric()), "118");
            themeViews.setTextViewText(id.applyAsInt(pack.owner().electricUnit()), "km");
            themeViews.setTextViewText(id.applyAsInt(pack.fuel()), "128");
            themeViews.setTextViewText(id.applyAsInt(pack.owner().fuelUnit()), "km");
            themeViews.setViewVisibility(id.applyAsInt("pbWidgetBattery"), View.VISIBLE);
            themeViews.setViewVisibility(id.applyAsInt("pbWidgetBatteryLow"), View.GONE);
            themeViews.setViewVisibility(id.applyAsInt("pbWidgetBatteryV2G"), View.GONE);
            themeViews.setProgressBar(id.applyAsInt("pbWidgetBattery"), 100, 63, false);
            setOwnerIcon(themeViews, id, res, pack, slots.get(0).icon(),
                    ownerIconName(res, pack, iconNames.get("locked"), prefix));
            setOwnerIcon(themeViews, id, res, pack, slots.get(1).icon(),
                    ownerIconName(res, pack, iconNames.get("climateOff"), prefix));
            setOwnerIcon(themeViews, id, res, pack, slots.get(2).icon(),
                    ownerIconName(res, pack, iconNames.get("find"), prefix));
            setOwnerIcon(themeViews, id, res, pack, slots.get(3).icon(),
                    ownerIconName(res, pack, iconNames.get("windowToggle"), prefix));
            ownerTime = publishOwnerRefresh(themeViews, card, id.applyAsInt(pack.time()), ownerTime);
            bindOwnerClicks(card, id, slots, slotActions, clicks, clickTargets);
            var themeReading = app.widgets.read();
            var themeControls = app.widgets.resolve();
            if (!Integer.valueOf(118).equals(themeReading.electricKm())
                    || !Integer.valueOf(128).equals(themeReading.fuelKm())
                    || !Integer.valueOf(63).equals(themeReading.electricPercent())
                    || !themeControls.keySet().containsAll(expectedActions))
                throw new AssertionError(prefix + " layout controls " + themeControls);
        }

        if (installedEnvelope != null && pack.version() == 1) {
            var v2 = new java.io.File(app.getFilesDir(), "deepal-v2.brandpack");
            try (var update = Files.newInputStream(v2.toPath())) {
                app.selectBrand(app.importBrandPack(update));
            }
            setOwnerIcon(views, id, res, pack, slots.get(0).icon(), iconNames.get("locked").get(0));
            setOwnerIcon(views, id, res, pack, slots.get(1).icon(), iconNames.get("climateOff").get(0));
            setOwnerIcon(views, id, res, pack, slots.get(2).icon(), iconNames.get("find").get(0));
            setOwnerIcon(views, id, res, pack, slots.get(3).icon(), iconNames.get("windowToggle").get(0));
            ownerTime = publishOwnerRefresh(views, card, id.applyAsInt(pack.time()), ownerTime);
            bindOwnerClicks(card, id, slots, slotActions, clicks, clickTargets);
            if (app.widgets.resolve().size() != 4) throw new AssertionError("Upgrade did not expose four controls");
            var upgraded = app.widgets.primary();
            if (upgraded == null || upgraded.id != card.id || app.isArmed() || !app.brand.externalControl())
                throw new AssertionError("Upgrade lost binding or control capability");
            return "PASS v1 to v2 upgrade preserved system widget ID " + upgraded.id
                    + "\nPASS " + pack.id() + " signed pack, four controls, phone and wear single-click, direction, revision, loading, duplicate, guest and three layouts\nWIRE="
                    + Base64.getEncoder().encodeToString(reply.toString().getBytes(StandardCharsets.UTF_8));
        }
        return "PASS " + pack.id() + " signed pack, four controls, phone and wear single-click, direction, revision, loading, duplicate, guest and three layouts\nWIRE="
                + Base64.getEncoder().encodeToString(reply.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, List<String>> ownerIconNames(byte[] envelope, BrandPack pack) throws Exception {
        JSONObject payload;
        if (envelope != null) {
            var signed = new JSONObject(new String(envelope, StandardCharsets.UTF_8));
            payload = new JSONObject(new String(Base64.getDecoder().decode(signed.getString("payload")),
                    StandardCharsets.UTF_8));
        } else {
            var rules = new java.io.File("brand-packs/" + pack.id().toLowerCase(Locale.ROOT) + ".json");
            payload = new JSONObject(new String(Files.readAllBytes(rules.toPath()), StandardCharsets.UTF_8));
        }
        var states = payload.getJSONObject("ownerButtons").getJSONObject("icons");
        Map<String, List<String>> result = new java.util.LinkedHashMap<>();
        for (String state : java.util.List.of("locked", "climateOff", "find", "windowToggle")) {
            var names = new java.util.ArrayList<String>();
            for (int index = 0; index < states.getJSONArray(state).length(); index++)
                names.add(states.getJSONArray(state).getString(index));
            result.put(state, java.util.Collections.unmodifiableList(names));
        }
        return result;
    }

    private static String ownerIconName(android.content.res.Resources res, BrandPack pack,
                                        List<String> names, String prefix) {
        for (String name : names)
            if (name.startsWith(prefix)
                    && res.getIdentifier(name, "drawable", pack.packageName()) != 0) return name;
        throw new AssertionError("Missing " + prefix + " owner icon");
    }

    private static java.time.LocalTime publishOwnerRefresh(RemoteViews views, GalaxyWidgets.Card card,
                                                             int timeId, java.time.LocalTime ownerTime) {
        java.time.LocalTime current = java.time.LocalTime.now().minusSeconds(30);
        ownerTime = current.isAfter(ownerTime) ? current : ownerTime.plusSeconds(1);
        views.setTextViewText(timeId, ownerTime.format(DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)));
        card.view.updateAppWidget(views);
        return ownerTime;
    }

    private static void bindOwnerClicks(GalaxyWidgets.Card card, ToIntFunction<String> id,
                                        java.util.List<BrandConfig.Slot> slots, Map<String, CarAction> slotActions,
                                        int[] clicks, Set<CarAction> clickTargets) {
        clickTargets.clear();
        for (BrandConfig.Slot slot : slots) {
            card.view.findViewById(id.applyAsInt(slot.container())).setOnClickListener(view -> {
                clicks[0]++;
                clickTargets.add(slotActions.get(slot.container()));
            });
        }
    }

    private static void setOwnerIcon(RemoteViews views, ToIntFunction<String> id,
                                     android.content.res.Resources res, BrandPack pack,
                                     String icon, String name) {
        int resource = res.getIdentifier(name, "drawable", pack.packageName());
        if (resource == 0) throw new AssertionError("Missing official icon " + name);
        views.setImageViewResource(id.applyAsInt(icon), resource);
    }
    private static String currentToken(ActionRouter router, WearTransport.Session session) {
        return router.confirmations.currentWearableToken(session);
    }

    private static final class FixtureTransport implements WearTransport {
        private final List<String> replies;

        FixtureTransport(List<String> replies) {
            this.replies = replies;
        }

        @Override public Availability probe() { return Availability.READY; }
        @Override public void connect() {}
        @Override public void send(String node, String text, java.util.function.Consumer<String> onFailure) {
            replies.add(text);
        }
        @Override public void close() {}
        @Override public String status() { return "fixture"; }
        @Override public List<String> connectedDevices() { return List.of("fixture"); }
    }
}
