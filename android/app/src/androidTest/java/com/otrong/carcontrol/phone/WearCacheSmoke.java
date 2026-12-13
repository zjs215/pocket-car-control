package com.otrong.carcontrol.phone;

import android.app.Instrumentation;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.RemoteViews;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;

/** Requires only the Galaxy emulator fixture. No official click intent is installed. */
final class WearCacheSmoke {
    @SuppressWarnings("unchecked")
    private static GalaxyWidgets host(Context ctx) throws Exception {
        var host = new GalaxyWidgets(ctx, ctx.getSharedPreferences("wear_cache_fixture", 0),
                new Handler(Looper.getMainLooper()), id -> {}, BrandConfig.GALAXY);
        var view = host.new HostedView(ctx);
        var card = new GalaxyWidgets.Card(view.getAppWidgetId(), view, new ArrayList<>());
        var cards = GalaxyWidgets.class.getDeclaredField("cards");
        cards.setAccessible(true);
        ((Map<Integer, GalaxyWidgets.Card>) cards.get(host)).put(card.id, card);
        return host;
    }

    static String exercise(Instrumentation runner) throws Exception {
        var ctx = runner.getTargetContext();
        var prefs = ctx.getSharedPreferences("wear_cache_fixture", 0);
        prefs.edit().clear().apply();
        var brand = BrandConfig.GALAXY;
        var pkg = brand.packageName;
        var res = ctx.getPackageManager().getResourcesForApplication(pkg);
        var format = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT);
        String time = LocalDateTime.now().minusMinutes(3).format(format);
        int layout = res.getIdentifier(brand.normalLayout, "layout", pkg);
        int clock = res.getIdentifier(brand.time, "id", pkg);
        int loading = res.getIdentifier("wg_tv_update_time_loading", "id", pkg);
        int refresh = res.getIdentifier(brand.refresh, "id", pkg);
        var result = new ArrayList<String>();
        var attempts = new AtomicInteger();
        var setup = new FutureTask<GalaxyWidgets>(() -> {
            var first = host(ctx);
            var valid = new RemoteViews(pkg, layout);
            valid.setTextViewText(clock, time);
            valid.setTextViewText(res.getIdentifier(brand.mileageValue, "id", pkg), "512");
            first.primary().view.updateAppWidget(valid);
            if (first.read().updatedAt() == 0) throw new AssertionError("fixture reading");
            int id = first.primary().id;
            var cache = new WearVehicleCache(prefs, brand.brand);
            cache.save(id, first.read(), Map.of(CarAction.LOCK, new BrandAdapter.Control(null, "unavailable")));
            if (cache.read(id + 1) != null || new WearVehicleCache(prefs, BrandConfig.LYNKCO.brand).read(id) != null)
                throw new AssertionError("wrong card or brand");
            var second = host(ctx);
            var frame = new RemoteViews(pkg, layout);
            frame.setViewVisibility(loading, View.VISIBLE);
            second.primary().view.updateAppWidget(frame);
            second.primary().view.findViewById(refresh).setOnClickListener(v -> attempts.incrementAndGet());
            second.refresh((state, note) -> result.add(state));
            second.supportWearRefresh(() -> true);
            second.supportWearRefresh(() -> true);
            return second;
        });
        runner.runOnMainSync(setup);
        var host = setup.get();
        Thread.sleep(9500);
        var verify = new FutureTask<String>(() -> {
            if (!result.equals(List.of("cached")) || attempts.get() != 2)
                throw new AssertionError("timeout or retry " + result + "/" + attempts.get());
            if (host.read().updatedAt() != 0) throw new AssertionError("cache became live");
            var response = WearVehicleCache.apply(BandMessage.reply("test", "cached", ""), host.cachedWearReading(false));
            var vehicle = response.getJSONObject("vehicle");
            if (vehicle.getInt("totalKm") != 512 || !vehicle.getString("updatedLabel").contains(time)
                    || !response.getBoolean("vehicleCached") || response.getJSONArray("available").length() != 0
                    || response.has("controlStates") || response.getJSONArray("mapped").length() != 1)
                throw new AssertionError("unsafe or empty cached reply");
            var fresh = new RemoteViews(pkg, layout);
            fresh.setViewVisibility(loading, View.GONE);
            fresh.setTextViewText(clock, LocalDateTime.now().format(format));
            fresh.setTextViewText(res.getIdentifier(brand.mileageValue, "id", pkg), "508");
            host.primary().view.updateAppWidget(fresh);
            if (host.cachedWearReading(false) != null || host.read().totalKm() != 508)
                throw new AssertionError("did not return to live");
            host.recheckAfterConfiguration();
            if (host.cachedWearReading(true) != null) throw new AssertionError("stale binding");
            return "PASS cold cache, one refresh retry, timeout, read-only status, live recovery, reset";
        });
        runner.runOnMainSync(verify);
        return verify.get();
    }
}
