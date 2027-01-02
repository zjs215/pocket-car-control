package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Guided 3-step car-side Bluetooth Key setup wizard for everyday car owners:
 * Step 1: Stand beside the car and tap the auto-recommended vehicle BLE beacon (zero hex/MAC jargon).
 * Step 2: Optional 1-tap Car Infotainment/Audio Bluetooth association to prevent in-cabin mislocking.
 * Step 3: Pick an automatic lock/unlock action preset and start foreground monitoring immediately.
 *
 * <p>Power users who are away from the vehicle or need custom prefix/MAC rules can jump directly
 * to {@link GenericKeyBindDialog} from the Step 1 footer link.
 */
final class KeySetupWizardDialog {
    private static final long SCAN_DURATION_MS = 12_000L;
    private static final long UI_REFRESH_THROTTLE_MS = 650L;
    private static final int DEFAULT_VISIBLE_LIMIT = 8;
    static final int WEAK_UNNAMED_NOISE_DBM = -80;

    interface CompletionHandler {
        /**
         * Saves the key binding, applies the chosen action preset toggles, and starts monitoring.
         * Returns {@code null} on success or a user-facing error string if binding failed.
         */
        String completeWizard(GenericKeyProfile profile, KeySetupAdvisor.ActionPreset preset);

        default String completeWizard(GenericKeyProfile profile,
                                      KeySetupAdvisor.ActionPreset preset,
                                      KeySetupAdvisor.DistancePreset distancePreset) {
            return completeWizard(profile, preset);
        }

        /** Opens the advanced manual rule dialog ({@link GenericKeyBindDialog}). */
        void openAdvancedManualDialog();
    }

    private record WizardCandidate(
            String address,
            String name,
            int rssi,
            boolean connectedGatt,
            boolean bonded,
            String serviceUuid,
            int manufacturerId) {

        String displayTitle() {
            return (name == null || name.isBlank()) ? "附近车机蓝牙设备" : name.trim();
        }

        boolean recommended(BrandConfig brand) {
            return KeySetupAdvisor.isRecommendedVehicleCandidate(brand, name, connectedGatt, bonded, rssi);
        }

        int score(BrandConfig brand) {
            return KeySetupAdvisor.scoreBleCandidate(
                    brand, name, rssi, connectedGatt, bonded,
                    !serviceUuid.isEmpty() || manufacturerId >= 0);
        }

        String friendlySubtitle(BrandConfig brand) {
            List<String> parts = new ArrayList<>(3);
            if (recommended(brand)) {
                parts.add("疑似本车 · 推荐点选");
            } else if (connectedGatt) {
                parts.add("当前已连接");
            } else if (bonded) {
                parts.add("已配对");
            }
            parts.add(KeySetupAdvisor.candidateSignalHint(rssi, connectedGatt, bonded));
            if (address != null && address.length() >= 5) {
                parts.add("尾号 " + address.substring(address.length() - 5));
            }
            return String.join(" · ", parts);
        }
    }

    private final Activity activity;
    private final GarageApp app;
    private final ThemeDialogs dialogs;
    private final GenericKeyBindDialog.BindingAdapter adapter;
    private final CompletionHandler completionHandler;
    private final BrandConfig expectedBrand;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final GenericKeyBroadcastParser.StickyNameCache nameCache = new GenericKeyBroadcastParser.StickyNameCache();
    private final Map<String, WizardCandidate> candidatesByMac = new LinkedHashMap<>();
    private final Set<String> seededBondedAddresses = new HashSet<>();

    private BluetoothLeScanner activeScanner;
    private ScanCallback activeScanCallback;
    private ScanCallback extendedScanCallback;
    private Runnable activeStopTimeout;
    private boolean scanning;
    private boolean showAllCandidates;
    private long lastRefreshAtMs;

    private int currentStep = 1;
    private String selectedKeyAddress = "";
    private String selectedKeyName = "";
    private GenericKeyProfile.MatchMode selectedMatchMode;
    private String selectedServiceUuid = "";
    private int selectedManufacturerId = GenericKeyProfile.NO_MANUFACTURER_ID;
    private String selectedConfirmedAddresses = "";
    private String selectedCarAudioAddress = "";
    private String selectedCarAudioName = "";
    private final CarAudioDeparturePicker departurePicker;
    private KeySetupAdvisor.ActionPreset selectedPreset = KeySetupAdvisor.ActionPreset.UNLOCK_AND_LOCK;
    private KeySetupAdvisor.DistancePreset selectedDistancePreset = KeySetupAdvisor.DistancePreset.STANDARD;

    private AlertDialog dialog;
    private LinearLayout stepHeaderRow;
    private LinearLayout stepBodyContainer;
    private ScrollView bodyScroll;

    KeySetupWizardDialog(Activity activity,
                         GarageApp app,
                         ThemeDialogs dialogs,
                         GenericKeyBindDialog.BindingAdapter adapter,
                         boolean currentUnlock,
                         boolean currentLock,
                         boolean currentNotice,
                         CompletionHandler completionHandler) {
        this.activity = activity;
        this.app = app;
        this.dialogs = dialogs;
        this.adapter = adapter;
        this.completionHandler = completionHandler;
        this.expectedBrand = adapter.expectedBrand();
        String vehicleId = app.activeVehicleId();
        TopHeaderAndCarAudioPolicy.CarAudioBinding audio = app.carAudioForVehicle(vehicleId);
        this.departurePicker = new CarAudioDeparturePicker(dialogs, vehicleId, audio);

        GenericKeyProfile existing = adapter.existingProfile();
        boolean hasExisting = existing != null && existing.isValid();
        if (hasExisting) {
            this.selectedKeyAddress = existing.address();
            this.selectedKeyName = existing.keyName();
            this.selectedMatchMode = existing.matchMode();
            this.selectedServiceUuid = existing.serviceUuid();
            this.selectedManufacturerId = existing.manufacturerId();
            this.selectedConfirmedAddresses = existing.confirmedAddresses();
            this.selectedCarAudioAddress = existing.carAudioAddress();
            this.selectedCarAudioName = existing.carAudioName();
        } else {
            this.selectedMatchMode = adapter.defaultMatchMode();
        }
        if (selectedCarAudioAddress.isEmpty() && audio.isBound()) {
            selectedCarAudioAddress = audio.address();
            selectedCarAudioName = audio.name();
        }
        this.selectedPreset = KeySetupAdvisor.ActionPreset.fromCurrent(
                currentUnlock, currentLock, currentNotice, !hasExisting);
        this.selectedDistancePreset = !hasExisting ? KeySetupAdvisor.DistancePreset.STANDARD : null;
    }

    KeySetupWizardDialog withInitialDistancePreset(KeySetupAdvisor.DistancePreset initialDistancePreset) {
        this.selectedDistancePreset = initialDistancePreset;
        return this;
    }

    AlertDialog show() {
        LinearLayout root = column();
        stepHeaderRow = row();
        add(root, stepHeaderRow, 0);

        stepBodyContainer = new LinearLayout(dialogs.context());
        stepBodyContainer.setOrientation(LinearLayout.VERTICAL);
        add(root, stepBodyContainer, 12);

        bodyScroll = new ScrollView(dialogs.context());
        bodyScroll.addView(root);

        dialog = dialogs.builder()
                .setTitle("绑定" + app.brand.name + "无感钥匙")
                .setView(bodyScroll)
                .setNegativeButton("取消", null)
                .setNeutralButton("上一步", null)
                .setPositiveButton("下一步", null)
                .create();

        dialog.setOnShowListener(shown -> {
            seedConnectedAndBondedCandidates();
            goToStep(1);
        });
        dialog.setOnDismissListener(dismissed -> stopLiveScan());
        dialog.show();
        return dialog;
    }

    private void goToStep(int step) {
        currentStep = Math.max(1, Math.min(3, step));
        if (currentStep != 1) {
            stopLiveScan();
        }
        renderStepHeader();
        stepBodyContainer.removeAllViews();
        if (currentStep == 1) {
            renderStep1PickCar();
        } else if (currentStep == 2) {
            renderStep2CarAudio();
        } else {
            renderStep3ActionsAndStart();
        }
        if (bodyScroll != null) {
            bodyScroll.post(() -> bodyScroll.scrollTo(0, 0));
        }
        syncDialogButtons();
    }

    private void renderStepHeader() {
        stepHeaderRow.removeAllViews();
        String[] labels = {"1. 车旁选车", "2. 车内防误锁", "3. 立即启用"};
        for (int i = 0; i < labels.length; i++) {
            int stepNum = i + 1;
            boolean active = currentStep == stepNum;
            boolean done = currentStep > stepNum;
            TextView pill = new TextView(dialogs.context());
            pill.setText((done ? "✓ " : "") + labels[i]);
            pill.setTextSize(12);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(dp(8), dp(6), dp(8), dp(6));
            if (active) {
                pill.setTypeface(Typeface.DEFAULT_BOLD);
                pill.setTextColor(dialogs.palette().accent());
            } else {
                pill.setTextColor(done ? dialogs.palette().ink() : dialogs.palette().muted());
            }
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(999));
            bg.setColor(dialogs.palette().control());
            bg.setStroke(dp(active ? 2 : 1), active ? dialogs.palette().accent() : dialogs.palette().border());
            pill.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) lp.setMarginStart(dp(6));
            stepHeaderRow.addView(pill, lp);
        }
    }

    private void syncDialogButtons() {
        if (dialog == null) return;
        Button back = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        Button next = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (back != null) {
            back.setVisibility(currentStep > 1 ? View.VISIBLE : View.GONE);
            back.setText("上一步");
            back.setOnClickListener(v -> goToStep(currentStep - 1));
        }
        if (next != null) {
            if (currentStep == 1) {
                boolean hasValidKey = buildCurrentProfile().isValid()
                        && (!adapter.requiresMacAddress() || !buildCurrentProfile().activeScanAddress().isEmpty());
                next.setText("下一步");
                next.setEnabled(hasValidKey);
                next.setAlpha(hasValidKey ? 1.0f : 0.45f);
                next.setOnClickListener(v -> {
                    if (hasValidKey) goToStep(2);
                });
            } else if (currentStep == 2) {
                next.setText(selectedCarAudioAddress.isEmpty() ? "暂不关联，下一步" : "下一步");
                next.setEnabled(true);
                next.setAlpha(1.0f);
                next.setOnClickListener(v -> goToStep(3));
            } else {
                next.setText("完成并开启监测");
                next.setEnabled(true);
                next.setAlpha(1.0f);
                next.setOnClickListener(v -> finishWizard());
            }
        }
    }

    private void renderStep1PickCar() {
        LinearLayout tipBox = surface(false);
        add(tipBox, heading("请站在爱车旁 1–3 米内"), 0);
        add(tipBox, summary("口袋车控通过车机蓝牙信号判断走近或离开，并自动联动首页顶部的「"
                + app.brand.name + "」官方卡片完成解闭锁，无需输入车机配对码。"), 4);
        add(stepBodyContainer, tipBox, 0);

        GenericKeyProfile existing = buildCurrentProfile();
        if (existing.isValid() && (!adapter.requiresMacAddress() || !existing.activeScanAddress().isEmpty())) {
            LinearLayout currentBox = surface(true);
            add(currentBox, heading("当前已选：" + existing.summaryLabel()), 0);
            add(currentBox, summary("直接点此继续下一步，或在下方重新点选附近的爱车信号"), 3);
            makeClickable(currentBox, () -> goToStep(2));
            add(stepBodyContainer, currentBox, 10);
        }

        LinearLayout scanRow = row();
        Button rescanBtn = button("重新搜车 (12秒)", null);
        scanRow.addView(rescanBtn, new LinearLayout.LayoutParams(0, -2, 1f));
        Button openOfficialBtn = button("打开" + app.brand.name + " App", this::openOfficialApp);
        LinearLayout.LayoutParams officialLp = new LinearLayout.LayoutParams(-2, -2);
        officialLp.setMarginStart(dp(8));
        scanRow.addView(openOfficialBtn, officialLp);
        add(stepBodyContainer, scanRow, 10);

        TextView scanHint = summary("正在搜索附近的车机蓝牙信号…");
        add(stepBodyContainer, scanHint, 6);

        LinearLayout listContainer = new LinearLayout(dialogs.context());
        listContainer.setOrientation(LinearLayout.VERTICAL);
        add(stepBodyContainer, listContainer, 8);

        Runnable[] renderListRef = new Runnable[1];
        Runnable renderList = () -> {
            listContainer.removeAllViews();
            List<KeySetupAdvisor.MergedBleCandidate> sorted = sortedCandidates();
            if (sorted.isEmpty()) {
                LinearLayout emptyBox = surface(false);
                add(emptyBox, label(scanning
                        ? "正在搜索附近爱车信号，请走近车门旁…"
                        : "暂未搜到附近车机蓝牙。建议点上方「打开" + app.brand.name + " App」确认官方蓝牙钥匙已连接，返回后点「重新搜车」。"), 0);
                add(listContainer, emptyBox, 0);
                return;
            }
            List<Integer> visibleIndices = KeySetupAdvisor.selectVisibleCandidateIndices(
                    sorted.size(), DEFAULT_VISIBLE_LIMIT, showAllCandidates,
                    idx -> {
                        KeySetupAdvisor.MergedBleCandidate c = sorted.get(idx);
                        return (c.connectedGatt() || c.bonded() || c.companionBonded())
                                && !KeySetupAdvisor.isLikelyNonCarPeripheralName(c.name());
                    });
            for (int pos = 0; pos < visibleIndices.size(); pos++) {
                KeySetupAdvisor.MergedBleCandidate item = sorted.get(visibleIndices.get(pos));
                boolean isRecommended = item.recommended(expectedBrand);
                boolean isSelected = (!selectedKeyAddress.isEmpty() && item.matchesAddress(selectedKeyAddress))
                        || (selectedMatchMode != GenericKeyProfile.MatchMode.ADDRESS_ONLY
                                && KeySetupAdvisor.hasUniqueVehicleKeyIdentity(expectedBrand, selectedKeyName)
                                && selectedKeyName.equalsIgnoreCase(item.name()));
                LinearLayout rowCard = surface(isRecommended || isSelected);
                makeClickable(rowCard, () -> {
                    selectCandidate(item);
                    syncDialogButtons();
                    goToStep(2);
                });
                TextView title = new TextView(dialogs.context());
                title.setText((isSelected ? "✓ " : "") + item.displayTitle("附近车机蓝牙设备"));
                title.setTextSize(15);
                title.setTypeface(Typeface.DEFAULT_BOLD);
                title.setTextColor(isRecommended ? dialogs.palette().accent() : dialogs.palette().ink());
                rowCard.addView(title);

                add(rowCard, summary(item.wizardFriendlySubtitle(expectedBrand)), 3);
                add(listContainer, rowCard, pos == 0 ? 0 : 8);
            }
            int remaining = sorted.size() - visibleIndices.size();
            if (remaining > 0) {
                Button showMore = button("展开其余 " + remaining + " 个蓝牙设备 ›", () -> {
                    showAllCandidates = true;
                    if (renderListRef[0] != null) renderListRef[0].run();
                });
                add(listContainer, showMore, 8);
            }
        };
        renderListRef[0] = renderList;

        rescanBtn.setOnClickListener(v -> startLiveScan(scanHint, rescanBtn, renderList));
        renderList.run();

        Button bondedBtn = button("未看到爱车？列出全部系统已配对设备 ›", () -> {
            int added = revealAllBondedDevices(renderList);
            scanHint.setText(added > 0
                    ? "已从系统配对列表补入 " + added + " 台设备，点一下爱车即可继续"
                    : "系统已配对设备均已在列表中，点一下爱车即可继续");
        });
        add(stepBodyContainer, bondedBtn, 12);

        Button advancedBtn = button("不在车旁 / 高级手动规则（前缀、MAC） ›", () -> {
            stopLiveScan();
            if (dialog != null) dialog.dismiss();
            completionHandler.openAdvancedManualDialog();
        });
        add(stepBodyContainer, advancedBtn, 8);

        startLiveScan(scanHint, rescanBtn, renderList);
    }

    private void selectCandidate(KeySetupAdvisor.MergedBleCandidate item) {
        String prevConfirmed = (KeySetupAdvisor.hasUniqueVehicleKeyIdentity(expectedBrand, item.name())
                && !selectedKeyName.isEmpty()
                && item.name().equalsIgnoreCase(selectedKeyName))
                ? selectedConfirmedAddresses : "";
        selectedKeyAddress = item.address();
        if (item.name() != null && !item.name().isBlank()) {
            selectedKeyName = item.name().trim();
            selectedMatchMode = GenericKeyProfile.MatchMode.EXACT_NAME;
        } else {
            selectedKeyName = "";
            selectedMatchMode = GenericKeyProfile.MatchMode.ADDRESS_ONLY;
        }
        selectedServiceUuid = item.serviceUuid();
        selectedManufacturerId = item.manufacturerId();
        selectedConfirmedAddresses = prevConfirmed.isEmpty()
                ? item.confirmedAddresses()
                : item.confirmedAddresses() + "," + prevConfirmed;
    }

    private void renderStep2CarAudio() {
        LinearLayout infoBox = surface(false);
        String chosenTitle = !selectedKeyName.isEmpty() ? selectedKeyName : ("钥匙尾号 " + tailOf(selectedKeyAddress));
        add(infoBox, heading("已选测距钥匙：" + chosenTitle), 0);
        add(infoBox, summary(GenericKeyCarAudioMonitor.wizardStep2Notice()), 4);
        add(stepBodyContainer, infoBox, 0);

        List<GenericKeyCarAudioMonitor.BondedCandidate> bonded =
                GenericKeyCarAudioMonitor.listBondedCarAudioCandidates(activity);
        List<GenericKeyCarAudioMonitor.BondedCandidate> ordered = new ArrayList<>(bonded);
        ordered.sort(Comparator
                .comparing(GenericKeyCarAudioMonitor.BondedCandidate::connected).reversed()
                .thenComparing((GenericKeyCarAudioMonitor.BondedCandidate c) ->
                        KeySetupAdvisor.matchesBrandKeyName(expectedBrand, c.name())).reversed()
                .thenComparing(GenericKeyCarAudioMonitor.BondedCandidate::likelyCarAudio).reversed());

        if (ordered.isEmpty()) {
            LinearLayout emptyAudio = surface(false);
            add(emptyAudio, label("手机暂未配对过车载多媒体蓝牙，可直接点下方「暂不关联，下一步」（日后随时可补充关联）。"), 0);
            add(stepBodyContainer, emptyAudio, 10);
        } else {
            add(stepBodyContainer, heading("点选您的车载音响蓝牙（可跳过）"), 12);
            int limit = Math.min(8, ordered.size());
            for (int i = 0; i < limit; i++) {
                GenericKeyCarAudioMonitor.BondedCandidate item = ordered.get(i);
                boolean selected = !selectedCarAudioAddress.isEmpty()
                        && selectedCarAudioAddress.equalsIgnoreCase(item.address());
                boolean recommended = item.connected()
                        || item.likelyCarAudio()
                        || KeySetupAdvisor.matchesBrandKeyName(expectedBrand, item.name());
                LinearLayout card = surface(selected || recommended);
                makeClickable(card, () -> {
                    selectedCarAudioAddress = item.address();
                    selectedCarAudioName = item.name();
                    syncDialogButtons();
                    goToStep(3);
                });
                String titleText = (selected ? "✓ " : "")
                        + ((item.name() == null || item.name().isBlank()) ? "车载蓝牙设备" : item.name().trim());
                TextView title = new TextView(dialogs.context());
                title.setText(titleText);
                title.setTextSize(14.5f);
                title.setTypeface(Typeface.DEFAULT_BOLD);
                title.setTextColor(selected ? dialogs.palette().accent() : dialogs.palette().ink());
                card.addView(title);

                List<String> tags = new ArrayList<>(3);
                if (item.connected()) tags.add("当前车机已连");
                else if (recommended) tags.add("车载音频推荐");
                tags.add("尾号 " + tailOf(item.address()));
                add(card, summary(String.join(" · ", tags)), 2);
                add(stepBodyContainer, card, i == 0 ? 6 : 8);
            }
        }

        if (!selectedCarAudioAddress.isEmpty()) {
            LinearLayout departureCard = surface(false);
            add(departureCard, departurePicker.build(), 0);
            add(stepBodyContainer, departureCard, 12);
            Button clearAudio = button("取消关联车载蓝牙", () -> {
                selectedCarAudioAddress = "";
                selectedCarAudioName = "";
                goToStep(2);
            });
            add(stepBodyContainer, clearAudio, 10);
        }
    }

    private void renderStep3ActionsAndStart() {
        GenericKeyProfile draft = buildCurrentProfile();
        LinearLayout summaryBox = surface(false);
        add(summaryBox, heading("即将绑定的配置"), 0);
        add(summaryBox, summary(draft.summaryLabel()
                + (draft.hasCarAudio() ? "" : " · 未关联车载音频（仅按距离控锁）")), 4);
        if (draft.hasCarAudio()) {
            add(summaryBox, summary(GenericKeyCarAudioMonitor.wizardStep3ActiveHint()
                    + " 已选「" + departurePicker.summary() + "」"), 4);
        }
        add(stepBodyContainer, summaryBox, 0);

        add(stepBodyContainer, heading("选择您希望生效的自动车锁方式"), 12);
        for (KeySetupAdvisor.ActionPreset preset : KeySetupAdvisor.ActionPreset.values()) {
            boolean chosen = selectedPreset == preset;
            LinearLayout presetCard = surface(chosen);
            makeClickable(presetCard, () -> {
                selectedPreset = preset;
                goToStep(3);
            });
            TextView title = new TextView(dialogs.context());
            title.setText((chosen ? "● " : "○ ") + preset.title);
            title.setTextSize(14.5f);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setTextColor(chosen ? dialogs.palette().accent() : dialogs.palette().ink());
            presetCard.addView(title);
            add(presetCard, summary(preset.subtitle), 3);
            add(stepBodyContainer, presetCard, 8);
        }

        if (selectedPreset.unlock || selectedPreset.lock) {
            add(stepBodyContainer, heading("触发距离快捷预设（近 / 中 / 远）"), 12);
            LinearLayout distCard = surface(false);
            LinearLayout distRow = row();
            KeySetupAdvisor.DistancePreset[] tiers = KeySetupAdvisor.DistancePreset.values();
            for (int i = 0; i < tiers.length; i++) {
                KeySetupAdvisor.DistancePreset tier = tiers[i];
                boolean activeTier = selectedDistancePreset == tier;
                Button tierBtn = button(tier.shortLabel, () -> {
                    selectedDistancePreset = tier;
                    goToStep(3);
                });
                int fill = activeTier ? dialogs.palette().primary() : dialogs.palette().surface();
                int stroke = activeTier ? dialogs.palette().accent() : dialogs.palette().border();
                tierBtn.setBackground(new SquircleDrawable(
                        fill, stroke, dp(13), Math.max(1f, dp(activeTier ? 2 : 1))));
                tierBtn.setTextColor(activeTier ? dialogs.palette().accent() : dialogs.palette().ink());
                tierBtn.setTypeface(Typeface.DEFAULT, activeTier ? Typeface.BOLD : Typeface.NORMAL);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
                if (i > 0) lp.setMarginStart(dp(6));
                distRow.addView(tierBtn, lp);
            }
            add(distCard, distRow, 0);
            if (selectedDistancePreset != null) {
                add(distCard, summary("已选「" + selectedDistancePreset.title + "」：" + selectedDistancePreset.subtitle), 6);
                if (selectedPreset.lock) {
                    String warn = KeySetupAdvisor.lockSafetyWarning(selectedDistancePreset.lockDbm);
                    if (!warn.isEmpty()) {
                        TextView warnView = summary(warn);
                        warnView.setTextColor(dialogs.isDay() ? 0xff8a4b08 : 0xffffd591);
                        add(distCard, warnView, 6);
                    }
                }
            } else {
                add(distCard, summary("当前保持您已保存的自定义距离微调；点选上方「近 / 中 / 远」可一键覆盖（后续也可在「自动车锁方案」中精细调节）。"), 6);
            }
            add(stepBodyContainer, distCard, 6);
        }

        if (!VendorKeepAlive.isIgnoringBatteryOptimizations(activity)) {
            LinearLayout keepAliveBox = surface(false);
            add(keepAliveBox, heading("建议顺手放行后台省电限制"), 0);
            add(keepAliveBox, summary("防止手机锁屏揣进口袋后被系统冻结蓝牙扫描，导致走到车边不自动开锁。"), 3);
            Button exemptBtn = button("一键设为「省电无限制」", () ->
                    VendorKeepAlive.requestIgnoreBatteryOptimizations(activity,
                            msg -> Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()));
            add(keepAliveBox, exemptBtn, 8);
            add(stepBodyContainer, keepAliveBox, 12);
        }
    }

    private void finishWizard() {
        if (app.brand != expectedBrand || !departurePicker.current(app)) {
            Toast.makeText(activity, "当前车辆已切换，请重新打开绑定向导", Toast.LENGTH_LONG).show();
            if (dialog != null) dialog.dismiss();
            return;
        }
        if (!app.isArmed()) {
            Toast.makeText(activity, "请先在首页开启「允许车控」后再完成绑定", Toast.LENGTH_LONG).show();
            return;
        }
        GenericKeyProfile finalProfile = buildCurrentProfile();
        if (!finalProfile.isValid() || (adapter.requiresMacAddress() && finalProfile.activeScanAddress().isEmpty())) {
            Toast.makeText(activity, "请先在第 1 步点选您的爱车蓝牙设备", Toast.LENGTH_LONG).show();
            goToStep(1);
            return;
        }
        String error = completionHandler.completeWizard(finalProfile, selectedPreset, selectedDistancePreset);
        if (error != null) {
            Toast.makeText(activity, error, Toast.LENGTH_LONG).show();
            return;
        }
        if (finalProfile.hasCarAudio()) departurePicker.save(app);
        if (dialog != null) {
            dialog.dismiss();
        }
        showFieldTestReadyDialog();
    }

    private void showFieldTestReadyDialog() {
        String tip = "无感钥匙已保存并开启后台监测！\n\n"
                + "现场试车小贴士：\n"
                + "• 测离开自动上锁：关好车门直接走远 6–10 米即可触发自动上锁；\n"
                + "• 测靠近自动解锁：因您当前已在车旁，系统默认处于「防原地重复开锁保护」状态——请先锁车走出 10 米外，再走回爱车门旁即可触发首次自动解锁。";
        dialogs.builder()
                .setTitle("无感钥匙已启用")
                .setMessage(tip)
                .setPositiveButton("我知道了", null)
                .show();
    }

    private GenericKeyProfile buildCurrentProfile() {
        String normAddr = GenericKeyProfile.normalizeMac(selectedKeyAddress);
        GenericKeyProfile.MatchMode mode = selectedMatchMode != null
                ? selectedMatchMode
                : (selectedKeyName.isEmpty() && !normAddr.isEmpty()
                        ? GenericKeyProfile.MatchMode.ADDRESS_ONLY
                        : GenericKeyProfile.MatchMode.EXACT_NAME);
        String name = mode == GenericKeyProfile.MatchMode.ADDRESS_ONLY ? "" : selectedKeyName;
        String confirmed = normAddr.isEmpty() ? ""
                : (selectedConfirmedAddresses.isEmpty() ? normAddr : selectedConfirmedAddresses);
        return new GenericKeyProfile(
                normAddr,
                name,
                mode,
                selectedServiceUuid,
                selectedManufacturerId,
                confirmed,
                selectedCarAudioAddress,
                selectedCarAudioName);
    }

    private List<KeySetupAdvisor.MergedBleCandidate> sortedCandidates() {
        List<KeySetupAdvisor.RawBleCandidate> raw = new ArrayList<>(candidatesByMac.size());
        for (WizardCandidate c : candidatesByMac.values()) {
            raw.add(new KeySetupAdvisor.RawBleCandidate(
                    c.address(), c.name(), c.rssi(), c.connectedGatt(), c.bonded(),
                    c.serviceUuid(), c.manufacturerId()));
        }
        return KeySetupAdvisor.mergeSameVehicleCandidates(expectedBrand, raw, selectedKeyAddress);
    }

    @SuppressLint("MissingPermission")
    private void seedConnectedAndBondedCandidates() {
        seededBondedAddresses.clear();
        CarKeyConnections gattSnapshot = CarKeyConnections.readFresh(activity);
        for (GalaxyKeyPeer peer : gattSnapshot.peers()) {
            if (!peer.lowEnergy()) continue;
            String addr = GenericKeyProfile.normalizeMac(peer.address());
            if (addr.isEmpty()) continue;
            String name = GenericKeyBroadcastParser.cleanDecodedName(peer.name());
            if (!name.isEmpty()) nameCache.resolve(addr, name, null, null);
            WizardCandidate prev = candidatesByMac.get(addr);
            candidatesByMac.put(addr, new WizardCandidate(
                    addr,
                    !name.isEmpty() ? name : (prev == null ? "" : prev.name()),
                    prev != null ? prev.rssi() : -127,
                    true,
                    prev != null && prev.bonded(),
                    prev != null ? prev.serviceUuid() : "",
                    prev != null ? prev.manufacturerId() : GenericKeyProfile.NO_MANUFACTURER_ID));
        }

        if (!GenericKeyCarAudioMonitor.canConnectBluetooth(activity)) return;
        BluetoothManager manager = activity.getSystemService(BluetoothManager.class);
        BluetoothAdapter btAdapter = manager == null ? null : manager.getAdapter();
        if (btAdapter == null || !btAdapter.isEnabled()) return;
        try {
            var bonded = btAdapter.getBondedDevices();
            if (bonded == null) return;
            for (BluetoothDevice dev : bonded) {
                if (dev == null) continue;
                String addr = GenericKeyProfile.normalizeMac(dev.getAddress());
                if (addr.isEmpty()) continue;
                seededBondedAddresses.add(addr);
                int type = dev.getType();
                BluetoothClass btClass = dev.getBluetoothClass();
                int majorClass = btClass == null ? -1 : btClass.getMajorDeviceClass();
                String name = GenericKeyBroadcastParser.cleanDecodedName(dev.getName());
                if (!KeySetupAdvisor.shouldIncludeBondedKeyCandidate(expectedBrand, type, majorClass, name)) {
                    continue;
                }
                if (!name.isEmpty()) nameCache.resolve(addr, name, null, null);
                WizardCandidate prev = candidatesByMac.get(addr);
                boolean activeLink = (prev != null && prev.connectedGatt())
                        || BleCarTransport.isLowEnergyDeviceConnected(manager, dev);
                candidatesByMac.put(addr, new WizardCandidate(
                        addr,
                        (prev != null && !prev.name().isEmpty()) ? prev.name() : name,
                        prev != null ? prev.rssi() : -127,
                        activeLink,
                        true,
                        prev != null ? prev.serviceUuid() : "",
                        prev != null ? prev.manufacturerId() : GenericKeyProfile.NO_MANUFACTURER_ID));
            }
        } catch (SecurityException | IllegalStateException ignored) {
        }
    }

    @SuppressLint("MissingPermission")
    private void startLiveScan(TextView scanHint, Button rescanBtn, Runnable renderList) {
        stopLiveScan();
        if (app.brand != expectedBrand || !app.isArmed()) {
            scanHint.setText("当前品牌已切换或允许车控已关闭");
            return;
        }
        seedConnectedAndBondedCandidates();
        renderList.run();
        if (GalaxyKeyScan.missingPermissions(activity).length != 0) {
            scanHint.setText("尚未授予附近设备扫描权限，可点底部进入手动规则填写");
            return;
        }
        BluetoothManager manager = activity.getSystemService(BluetoothManager.class);
        BluetoothAdapter btAdapter = manager == null ? null : manager.getAdapter();
        if (btAdapter == null || !btAdapter.isEnabled()) {
            scanHint.setText("手机系统蓝牙尚未开启，请打开蓝牙后点「重新搜车」");
            return;
        }
        BluetoothLeScanner scanner = btAdapter.getBluetoothLeScanner();
        if (scanner == null) {
            scanHint.setText("系统蓝牙扫描暂不可用，请从已连接设备中选择或使用底部手动规则");
            return;
        }

        ScanCallback callback = new ScanCallback() {
            @Override public void onScanResult(int callbackType, ScanResult result) {
                if (activeScanCallback != this || !scanning || currentStep != 1) return;
                mergeBleScanResult(result, renderList);
            }

            @Override public void onScanFailed(int errorCode) {
                main.post(() -> {
                    stopLiveScan();
                    rescanBtn.setText("重新搜车 (12秒)");
                    scanHint.setText("蓝牙扫描受限，请稍后重试或点底部手动填写");
                });
            }
        };

        try {
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .setReportDelay(0L)
                    .build();
            this.activeScanner = scanner;
            this.activeScanCallback = callback;
            this.scanning = true;
            try {
                scanner.startScan(null, settings, callback);
            } catch (RuntimeException vendorRequiresFilterList) {
                scanner.startScan(List.of(new ScanFilter.Builder().build()), settings, callback);
            }
            startExtendedScan(btAdapter, scanner, renderList);
            rescanBtn.setText("正在搜车…");
            scanHint.setText("正在搜索附近爱车信号（点一下列表中的爱车即可进入下一步）");
            Runnable timeoutTask = new Runnable() {
                @Override public void run() {
                    if (activeStopTimeout != this || !scanning) return;
                    stopLiveScan();
                    rescanBtn.setText("重新搜车 (12秒)");
                    scanHint.setText("本轮搜索完成，点击列表中的爱车即可进入下一步");
                    renderList.run();
                }
            };
            this.activeStopTimeout = timeoutTask;
            main.postDelayed(timeoutTask, SCAN_DURATION_MS);
        } catch (RuntimeException unavailable) {
            stopLiveScan();
            scanHint.setText("蓝牙搜索暂无法启动，请从已连设备中选择或点底部手动填写");
        }
    }

    private void mergeBleScanResult(ScanResult result, Runnable renderList) {
        if (result == null || result.getDevice() == null) return;
        if (activity.isFinishing() || app.brand != expectedBrand || !app.isArmed() || currentStep != 1) {
            main.post(this::stopLiveScan);
            return;
        }
        String addr;
        try {
            addr = GenericKeyProfile.normalizeMac(result.getDevice().getAddress());
        } catch (SecurityException denied) {
            return;
        }
        if (addr.isEmpty()) return;
        WizardCandidate prev = candidatesByMac.get(addr);
        boolean isBonded = seededBondedAddresses.contains(addr) || (prev != null && prev.bonded());
        boolean isConnected = prev != null && prev.connectedGatt();
        int rssi = result.getRssi();
        boolean allowSystemName = GenericKeyBroadcastParser.shouldAllowWizardSystemNameLookup(
                isConnected, isBonded, rssi, WEAK_UNNAMED_NOISE_DBM);
        GenericKeyBroadcastParser.ParsedAd parsed = GenericKeyBroadcastParser.parseScanResult(
                result, nameCache, allowSystemName);
        String mergedName = !parsed.name().isEmpty() ? parsed.name() : (prev == null ? "" : prev.name());
        if (mergedName.isEmpty() && !isConnected && !isBonded && rssi < WEAK_UNNAMED_NOISE_DBM) {
            return;
        }
        String mergedUuid = !parsed.firstServiceUuid().isEmpty()
                ? parsed.firstServiceUuid() : (prev == null ? "" : prev.serviceUuid());
        int mergedMfg = parsed.firstManufacturerId() >= 0
                ? parsed.firstManufacturerId()
                : (prev == null ? GenericKeyProfile.NO_MANUFACTURER_ID : prev.manufacturerId());
        candidatesByMac.put(addr, new WizardCandidate(
                addr,
                mergedName,
                result.getRssi(),
                isConnected,
                isBonded,
                mergedUuid,
                mergedMfg));

        long now = System.currentTimeMillis();
        if (now - lastRefreshAtMs >= UI_REFRESH_THROTTLE_MS) {
            lastRefreshAtMs = now;
            main.post(() -> {
                if (!scanning || currentStep != 1) return;
                renderList.run();
            });
        }
    }

    @SuppressLint("MissingPermission")
    private void startExtendedScan(BluetoothAdapter btAdapter, BluetoothLeScanner scanner, Runnable renderList) {
        try {
            if (btAdapter == null || !btAdapter.isLeExtendedAdvertisingSupported()) return;
            ScanSettings extended = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .setReportDelay(0L)
                    .setLegacy(false)
                    .setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
                    .build();
            ScanCallback callback = new ScanCallback() {
                @Override public void onScanResult(int callbackType, ScanResult result) {
                    if (extendedScanCallback != this || !scanning || currentStep != 1) return;
                    mergeBleScanResult(result, renderList);
                }

                @Override public void onScanFailed(int errorCode) {
                    // Optional extended PHY scan must never tear down the primary legacy scan.
                }
            };
            extendedScanCallback = callback;
            scanner.startScan(null, extended, callback);
        } catch (RuntimeException | LinkageError unsupported) {
            extendedScanCallback = null;
        }
    }

    /** Last-resort fallback picker listing every system-bonded device regardless of CoD/name filter. */
    @SuppressLint("MissingPermission")
    private int revealAllBondedDevices(Runnable renderList) {
        if (!GenericKeyCarAudioMonitor.canConnectBluetooth(activity)) return 0;
        BluetoothManager manager = activity.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null || !adapter.isEnabled()) return 0;
        int added = 0;
        try {
            var bonded = adapter.getBondedDevices();
            if (bonded != null) {
                for (BluetoothDevice dev : bonded) {
                    if (dev == null) continue;
                    String addr = GenericKeyProfile.normalizeMac(dev.getAddress());
                    if (addr.isEmpty()) continue;
                    seededBondedAddresses.add(addr);
                    if (candidatesByMac.containsKey(addr)) continue;
                    String name = GenericKeyBroadcastParser.cleanDecodedName(dev.getName());
                    if (!name.isEmpty()) nameCache.resolve(addr, name, null, null);
                    boolean activeLink = BleCarTransport.isLowEnergyDeviceConnected(manager, dev);
                    candidatesByMac.put(addr, new WizardCandidate(
                            addr, name, -127, activeLink, true, "", GenericKeyProfile.NO_MANUFACTURER_ID));
                    added++;
                }
            }
        } catch (SecurityException | IllegalStateException ignored) {
        }
        showAllCandidates = true;
        renderList.run();
        return added;
    }

    @SuppressLint("MissingPermission")
    private void stopLiveScan() {
        if (activeStopTimeout != null) {
            main.removeCallbacks(activeStopTimeout);
            activeStopTimeout = null;
        }
        scanning = false;
        ScanCallback cb = activeScanCallback;
        ScanCallback extCb = extendedScanCallback;
        BluetoothLeScanner scanner = activeScanner;
        activeScanCallback = null;
        extendedScanCallback = null;
        activeScanner = null;
        if (scanner != null && cb != null) {
            try {
                scanner.stopScan(cb);
            } catch (RuntimeException ignored) {
            }
        }
        if (scanner != null && extCb != null) {
            try {
                scanner.stopScan(extCb);
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void openOfficialApp() {
        Intent launch = activity.getPackageManager().getLaunchIntentForPackage(app.brand.packageName);
        if (launch != null) {
            try {
                activity.startActivity(launch);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
            }
        }
        Toast.makeText(activity, "请安装并打开" + app.brand.appName + " App", Toast.LENGTH_SHORT).show();
    }

    private static String tailOf(String mac) {
        if (mac == null) return "";
        return mac.length() >= 5 ? mac.substring(mac.length() - 5) : mac;
    }

    private void makeClickable(LinearLayout card, Runnable onClick) {
        int ripple = (dialogs.palette().accent() & 0x00ffffff) | 0x26000000;
        card.setForeground(new RippleDrawable(
                ColorStateList.valueOf(ripple), null,
                new SquircleDrawable(Color.WHITE, 0, dp(16), 0f)));
        card.setClickable(true);
        card.setFocusable(true);
        HandheldMotion.attachSpringPress(card);
        card.setOnClickListener(v -> onClick.run());
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(dialogs.context());
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        layout.setPadding(pad, dp(10), pad, dp(8));
        return layout;
    }

    private LinearLayout surface(boolean highlighted) {
        LinearLayout layout = new LinearLayout(dialogs.context());
        layout.setOrientation(LinearLayout.VERTICAL);
        int fill = highlighted ? dialogs.palette().primary() : dialogs.palette().control();
        int stroke = highlighted ? dialogs.palette().accent() : dialogs.palette().border();
        layout.setBackground(new SquircleDrawable(
                fill, stroke, dp(16), Math.max(1f, dp(highlighted ? 2 : 1))));
        int pad = dp(13);
        layout.setPadding(pad, dp(11), pad, dp(11));
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(dialogs.context());
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private Button button(String text, Runnable onClick) {
        Button btn = new Button(dialogs.context());
        dialogs.styleField(btn);
        btn.setAllCaps(false);
        btn.setLetterSpacing(0f);
        btn.setText(text);
        if (onClick != null) btn.setOnClickListener(v -> onClick.run());
        return btn;
    }

    private TextView heading(String text) {
        TextView view = new TextView(dialogs.context());
        view.setText(text);
        view.setTextSize(14);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setTextColor(dialogs.palette().ink());
        view.setGravity(Gravity.START);
        return view;
    }

    private TextView label(String text) {
        TextView view = new TextView(dialogs.context());
        view.setText(text);
        view.setTextSize(13);
        view.setTextColor(dialogs.palette().ink());
        view.setGravity(Gravity.START);
        return view;
    }

    private TextView summary(String text) {
        TextView view = new TextView(dialogs.context());
        view.setText(text);
        view.setTextSize(12);
        view.setTextColor(dialogs.palette().muted());
        view.setLineSpacing(dp(2), 1f);
        view.setGravity(Gravity.START);
        return view;
    }

    private void add(LinearLayout parent, View child, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(topDp);
        parent.addView(child, lp);
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
