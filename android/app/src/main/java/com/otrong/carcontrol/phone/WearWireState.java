package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.appearance.ThemeConfig;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Map;
import java.util.Set;

/**
 * Pure, side-effect-free wire payload assembly for wearable live control state, raster asset
 * descriptors and BlueOS compact state fields. Diagnostic logging and storage I/O remain in
 * {@link GarageApp} so every wire branch can be verified with plain JVM inputs.
 */
final class WearWireState {
    private WearWireState() {}

    record LiveControlsInput(
            BrandConfig brand,
            Map<CarAction, BrandAdapter.Control> controls,
            Set<CarAction> busy,
            String initialNotice,
            boolean strictRefreshStale,
            boolean switchStateCheck,
            ActionRouter.ControlPause pause,
            boolean showsLastReading,
            boolean includeRasterAssets,
            boolean velaLiteSession,
            boolean allowCacheWrite,
            boolean dialDisablesCarImage,
            boolean cardDisablesCarImage,
            Map<String, CarImage.Packaged> actionIcons,
            CarImage.Packaged overrideCarImage,
            CarImage.Packaged wearCarImage,
            boolean hasFullCarImage,
            boolean hasUpdatedReading,
            boolean hasRetainedDisplayCarImage,
            boolean primaryCarImageRefreshing,
            boolean alreadyLoggedMissingCarImage,
            boolean foregroundLaunchEnabled,
            ShizukuJump.PrereqSnapshot shizukuPrereq,
            LearnedExecutionStore.BrandSnapshot learnedForeground) {
        LiveControlsInput(
                BrandConfig brand,
                Map<CarAction, BrandAdapter.Control> controls,
                Set<CarAction> busy,
                String initialNotice,
                boolean strictRefreshStale,
                boolean switchStateCheck,
                ActionRouter.ControlPause pause,
                boolean showsLastReading,
                boolean includeRasterAssets,
                boolean velaLiteSession,
                boolean allowCacheWrite,
                boolean dialDisablesCarImage,
                boolean cardDisablesCarImage,
                Map<String, CarImage.Packaged> actionIcons,
                CarImage.Packaged overrideCarImage,
                CarImage.Packaged wearCarImage,
                boolean hasFullCarImage,
                boolean hasUpdatedReading,
                boolean hasRetainedDisplayCarImage,
                boolean primaryCarImageRefreshing,
                boolean alreadyLoggedMissingCarImage) {
            this(brand, controls, busy, initialNotice, strictRefreshStale, switchStateCheck, pause,
                    showsLastReading, includeRasterAssets, velaLiteSession, allowCacheWrite,
                    dialDisablesCarImage, cardDisablesCarImage, actionIcons, overrideCarImage,
                    wearCarImage, hasFullCarImage, hasUpdatedReading, hasRetainedDisplayCarImage,
                    primaryCarImageRefreshing, alreadyLoggedMissingCarImage, true, null, null);
        }
    }

    record CarImageLogDecision(boolean nextLoggedMissingCarImage, boolean emitMissingEvent) {}

    static CarImageLogDecision populateLiveControlsAndAssets(
            JSONObject response,
            JSONArray available,
            LiveControlsInput in) throws JSONException {
        BrandConfig brand = in.brand();
        Map<CarAction, BrandAdapter.Control> controls = in.controls();
        Set<CarAction> busy = in.busy();
        boolean switchStateCheck = in.switchStateCheck();

        String notice = in.initialNotice() == null ? "" : in.initialNotice();
        String appName = brand == null ? "" : brand.appName;
        String globalFgBlock = notice.isEmpty()
                ? ForegroundLaunchPolicy.wearStatusForegroundBlockNotice(
                        brand, in.foregroundLaunchEnabled(), appName, in.shizukuPrereq(), in.learnedForeground())
                : "";
        if (!globalFgBlock.isEmpty()) {
            notice = globalFgBlock;
        } else if (notice.isEmpty() && controls.isEmpty() && in.strictRefreshStale()) {
            notice = "请在手机或表端刷新" + brand.name + "车况";
        }

        putControlDisplay(response, brand, controls, brand == BrandConfig.LYNKCO, busy, switchStateCheck);

        JSONObject blocked = new JSONObject();
        JSONObject directions = new JSONObject();
        JSONArray tapActions = new JSONArray();
        for (Map.Entry<CarAction, BrandAdapter.Control> entry : controls.entrySet()) {
            String id = entry.getKey().id;
            BrandAdapter.Control control = entry.getValue();
            boolean directionBlocked = !switchStateCheck && isDirectionUnknownBlock(control);
            if (control.ready() || directionBlocked) {
                BrandAdapter.Target target = control.target();
                if (entry.getKey() == CarAction.LOCK) response.put("lockState", target.lockState());
                if (control.wearDirection() != null) directions.put(id, control.wearDirection().id);
                if (control.statelessTap() && (entry.getKey().isWindow() || entry.getKey().isSwitch())) {
                    tapActions.put(id);
                }
            }
            String actionFgBlock = ForegroundLaunchPolicy.prepareBlockedHint(
                    brand,
                    entry.getKey(),
                    control.wearDirection(),
                    control.ready() || control.wearDirection() != null,
                    in.foregroundLaunchEnabled(),
                    appName,
                    true,
                    in.shizukuPrereq(),
                    in.learnedForeground());
            if (!globalFgBlock.isEmpty()) {
                blocked.put(id, !actionFgBlock.isEmpty() ? actionFgBlock : globalFgBlock);
                continue;
            }
            if (!notice.isEmpty()) continue;
            if (busy.contains(entry.getKey())) {
                blocked.put(id, ActionRouter.ControlPause.FUNCTION.message);
            } else if (!actionFgBlock.isEmpty()) {
                blocked.put(id, actionFgBlock);
            } else if (control.ready() || directionBlocked) {
                available.put(id);
            } else {
                blocked.put(id, ControlPolicy.decorateWearDirectionBlockReason(
                        control.blockedReason(), isDirectionUnknownBlock(control), switchStateCheck));
            }
        }
        if (tapActions.length() > 0) response.put("tapActions", tapActions);
        if (!notice.isEmpty()) response.put("controlNotice", notice);
        if (blocked.length() > 0) response.put("blocked", blocked);

        boolean nextLoggedMissing = in.alreadyLoggedMissingCarImage();
        boolean emitMissingEvent = false;

        if (in.includeRasterAssets()) {
            Map<String, CarImage.Packaged> icons = in.actionIcons();
            if (icons != null && !icons.isEmpty()) {
                JSONObject iconsJson = new JSONObject();
                for (Map.Entry<String, CarImage.Packaged> icon : icons.entrySet()) {
                    CarImage.Packaged packaged = icon.getValue();
                    iconsJson.put(icon.getKey(),
                            new JSONArray().put(packaged.hash()).put(packaged.chunks().size()));
                }
                response.put("actionIcons", iconsJson);
            }

            if (in.dialDisablesCarImage()) {
                response.put("noCarImage", true);
            } else if (in.overrideCarImage() != null) {
                nextLoggedMissing = false;
                response.put("carImageHash", in.overrideCarImage().hash())
                        .put("carImageChunks", in.overrideCarImage().chunks().size());
            } else if (!in.allowCacheWrite()) {
                response.put("noCarImage", true);
            } else if (in.wearCarImage() != null) {
                nextLoggedMissing = false;
                response.put("carImageHash", in.wearCarImage().hash())
                        .put("carImageChunks", in.wearCarImage().chunks().size());
            } else if (in.velaLiteSession() && in.hasFullCarImage()) {
                response.put("noCarImage", true);
            } else {
                if (in.cardDisablesCarImage()) {
                    response.put("noCarImage", true);
                }
                if (!nextLoggedMissing
                        && in.hasUpdatedReading()
                        && !in.hasRetainedDisplayCarImage()
                        && !in.primaryCarImageRefreshing()) {
                    nextLoggedMissing = true;
                    emitMissingEvent = true;
                }
            }
        }

        ActionRouter.ControlPause pause = in.pause();
        response.put("controlDirections", directions)
                .put("vehicleCached", in.showsLastReading())
                .put("phoneConfirmation", pause == ActionRouter.ControlPause.PHONE_CONFIRM)
                .put("controlPending", pause != ActionRouter.ControlPause.NONE);
        return new CarImageLogDecision(nextLoggedMissing, emitMissingEvent);
    }

    static JSONObject applyBlueOsHelloFields(
            JSONObject hello,
            JSONObject sanitizedTheme,
            JSONObject bandDisplayJson,
            boolean liteSession) throws JSONException {
        hello.remove("autoExitSeconds");
        JSONArray features = new JSONArray().put("confirm").put("cancel").put("refresh");
        if (!liteSession) {
            features.put(ThemeConfig.FEATURE);
        }
        features.put(BandDisplay.FEATURE)
                .put(BandMessage.COMPACT_EXECUTE_ACK)
                .put(BandMessage.OPEN_PHONE_FEATURE)
                .put(BandMessage.WAITING_UNLOCK_FEATURE)
                .put(BandMessage.CANCEL_ACK_FEATURE)
                .put(BandMessage.SWITCH_VEHICLE_FEATURE);
        hello.put("features", features);
        if (!liteSession && sanitizedTheme != null) hello.put("theme", sanitizedTheme);
        else hello.remove("theme");
        if (bandDisplayJson != null) hello.put("bandDisplay", bandDisplayJson);
        else hello.remove("bandDisplay");
        return hello;
    }

    static JSONObject compactBlueOsHelloReplyFor20B(JSONObject hello) {
        if (hello == null) return null;
        hello.remove("dial");
        hello.remove("theme");
        hello.remove("bandDisplay");
        hello.remove("haptics");
        hello.remove("trigger");
        hello.remove("vehicleType");
        hello.remove("autoExitSeconds");
        return hello;
    }

    static boolean isBlueOsCompactConfirmReply(JSONObject reply) {
        return reply != null
                && "confirm".equals(reply.optString("status"))
                && !reply.optString("token").isEmpty();
    }

    static JSONObject applyBlueOsStateFields(
            JSONObject response,
            JSONObject sanitizedTheme,
            JSONObject bandDisplayJson) throws JSONException {
        response.remove("actionIcons");
        response.remove("carImageHash");
        response.remove("carImageChunks");
        response.remove("carCropHash");
        response.remove("carCropChunks");
        response.remove("noCarImage");
        response.remove("autoExitSeconds");
        response.remove("mode");
        response.remove("switchStateCheck");
        response.remove("brandControls");
        response.remove("refreshBeforePrepare");
        if ("ready".equals(response.optString("status"))
                && "已读取手机车况".equals(response.optString("message"))) {
            response.remove("message");
        }
        WearVehicleSwitchProtocol.compactVehiclesForBle(response);
        if (sanitizedTheme != null) response.put("theme", sanitizedTheme);
        else response.remove("theme");
        response.put("bandDisplay", bandDisplayJson);
        return response;
    }

    static boolean isDirectionUnknownBlock(BrandAdapter.Control control) {
        return control != null && !control.ready() && control.target() != null
                && ("unknown".equals(control.slotState())
                || (control.blockedReason() != null && control.blockedReason().contains("方向")));
    }

    static void putControlDisplay(
            JSONObject response,
            BrandConfig brand,
            Map<CarAction, BrandAdapter.Control> controls,
            boolean lynk,
            Set<CarAction> busy,
            boolean switchStateCheck) throws JSONException {
        JSONArray mapped = new JSONArray();
        JSONObject labels = new JSONObject();
        JSONObject states = new JSONObject();
        for (Map.Entry<CarAction, BrandAdapter.Control> entry : controls.entrySet()) {
            CarAction action = entry.getKey();
            String id = action.id;
            BrandAdapter.Control control = entry.getValue();
            mapped.put(id);
            if (!control.slotLabel().isEmpty()) {
                labels.put(id, control.slotLabel());
            } else if (brand != null && brand.canonicalControlAction(action) != action) {
                String fallbackLabel = brand.defaultActionLabel(action);
                if (!fallbackLabel.isEmpty()) labels.put(id, fallbackLabel);
            }
            boolean directionBlocked = !switchStateCheck && isDirectionUnknownBlock(control);
            String state = busy.contains(entry.getKey())
                    ? "loading"
                    : (directionBlocked ? "" : control.slotState());
            if (!state.isEmpty()) states.put(id, state);
        }
        response.put("mapped", mapped);
        if (lynk || labels.length() > 0) response.put("controlLabels", labels);
        if (states.length() > 0) response.put("controlStates", states);
    }
}
