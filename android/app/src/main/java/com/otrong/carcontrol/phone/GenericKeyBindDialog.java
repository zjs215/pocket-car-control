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
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Unified 3-in-1 Generic Bluetooth Key configuration dialog:
 * (1) Connected GATT/HID + Bonded BLE + 12s live nearby BLE scan candidate picker (UTF-8/GB18030 AD name decoding),
 * (2) Manual / editable exact-name, name-prefix, or MAC matching rules with live signal preview, and
 * (3) Optional associated Car Infotainment/Audio Bluetooth picker for in-car mislock suppression & departure assist.
 */
final class GenericKeyBindDialog {
    private static final long SCAN_DURATION_MS = 12_000L;
    private static final long UI_REFRESH_THROTTLE_MS = 650L;
    private static final int DEFAULT_VISIBLE_LIMIT = 12;

    private record DiscoveredKeyCandidate(
            String address,
            String name,
            int rssi,
            boolean connectedGatt,
            boolean bonded,
            String serviceUuid,
            int manufacturerId,
            long seenAtMs) {

        String displayTitle() {
            return (name == null || name.isBlank()) ? "未命名蓝牙设备" : name.trim();
        }

        String displaySubtitle(BrandConfig brand) {
            List<String> parts = new ArrayList<>(5);
            if (KeySetupAdvisor.isRecommendedVehicleCandidate(brand, name, connectedGatt, bonded, rssi)) {
                parts.add("疑似本车");
            }
            if (connectedGatt) parts.add("已连 BLE");
            else if (bonded) parts.add("已配对");
            if (rssi > -127 && rssi < 0) parts.add(KeySetupAdvisor.shortMeterHint(rssi) + " (" + rssi + " dBm)");
            if (!serviceUuid.isEmpty() || manufacturerId >= 0) parts.add("支持息屏唤醒");
            parts.add(address);
            return String.join(" · ", parts);
        }
    }

    interface BindingAdapter {
        BrandConfig expectedBrand();
        GenericKeyProfile existingProfile();
        GenericKeyProfile.MatchMode defaultMatchMode();
        String nameHint();
        boolean requiresMacAddress();
        String ruleNote();
        String audioSectionSummary();
        String saveAndBind(GenericKeyProfile draft, boolean keepExisting);
        default boolean hasScreenOffHardwareNote() { return true; }
    }

    private final Activity activity;
    private final GarageApp app;
    private final ThemeDialogs dialogs;
    private final Runnable onBound;
    private final BindingAdapter adapter;
    private final BrandConfig expectedBrand;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final GenericKeyBroadcastParser.StickyNameCache nameCache = new GenericKeyBroadcastParser.StickyNameCache();
    static final int WEAK_UNNAMED_NOISE_DBM = -82;
    private final Map<String, DiscoveredKeyCandidate> candidatesByMac = new LinkedHashMap<>();
    private final Set<String> seededBondedAddresses = new HashSet<>();

    private BluetoothLeScanner activeScanner;
    private ScanCallback activeScanCallback;
    private boolean scanning;
    private boolean showAllCandidates;
    private long lastListRefreshAtMs;

    private GenericKeyProfile.MatchMode selectedMode;
    private String capturedServiceUuid = "";
    private int capturedManufacturerId = GenericKeyProfile.NO_MANUFACTURER_ID;
    private String confirmedAddresses = "";
    private String selectedCarAudioAddress = "";
    private String selectedCarAudioName = "";

    private Runnable activeStopTimeout;

    GenericKeyBindDialog(Activity activity, GarageApp app, ThemeDialogs dialogs, Runnable onBound) {
        this(activity, app, dialogs, onBound, genericAdapter(app));
    }

    GenericKeyBindDialog(Activity activity, GarageApp app, ThemeDialogs dialogs, Runnable onBound,
                         BindingAdapter adapter) {
        this.activity = activity;
        this.app = app;
        this.dialogs = dialogs;
        this.onBound = onBound;
        this.adapter = adapter;
        this.expectedBrand = adapter.expectedBrand();
    }

    static BindingAdapter genericAdapter(GarageApp app) {
        BrandConfig brand = app.brand;
        return new BindingAdapter() {
            @Override public BrandConfig expectedBrand() { return brand; }
            @Override public GenericKeyProfile existingProfile() { return app.genericKey.profile(); }
            @Override public GenericKeyProfile.MatchMode defaultMatchMode() { return GenericKeyProfile.MatchMode.EXACT_NAME; }
            @Override public String nameHint() { return "如 ZEEKR_1234 或前缀 ZEEKR_"; }
            @Override public boolean requiresMacAddress() { return false; }
            @Override public String ruleNote() { return ""; }
            @Override public String audioSectionSummary() {
                return GenericKeyCarAudioMonitor.bindingSectionNotice();
            }
            @Override public String saveAndBind(GenericKeyProfile draft, boolean keepExisting) {
                GenericKeyAutomation.ReviewedWidget topCard = app.genericKey.topCard();
                if (topCard == null) {
                    return "请先刷新顶部" + app.brand.name + "小组件显示正常车况后再绑定";
                }
                if (!app.genericKey.bind(draft, topCard, keepExisting)) {
                    return "车卡或授权状态已变化，请重试";
                }
                return null;
            }
        };
    }

    AlertDialog show() {
        GenericKeyProfile existing = adapter.existingProfile();
        selectedMode = existing.isValid() ? existing.matchMode() : adapter.defaultMatchMode();
        capturedServiceUuid = existing.serviceUuid();
        capturedManufacturerId = existing.manufacturerId();
        confirmedAddresses = existing.confirmedAddresses();
        selectedCarAudioAddress = existing.carAudioAddress();
        selectedCarAudioName = existing.carAudioName();
        String vehicleId = app.activeVehicleId();
        TopHeaderAndCarAudioPolicy.CarAudioBinding audio = app.carAudioForVehicle(vehicleId);
        if (selectedCarAudioAddress.isEmpty() && audio.isBound()) {
            selectedCarAudioAddress = audio.address();
            selectedCarAudioName = audio.name();
        }
        CarAudioDeparturePicker departurePicker = new CarAudioDeparturePicker(dialogs, vehicleId, audio);

        LinearLayout content = column();

        // Section 1: Candidate discovery
        add(content, heading("1. 扫描或选择无感钥匙"), 0);
        LinearLayout discoveryCard = surface();
        TextView scanStatus = summary("点击下方设备可自动填入名称、MAC 与息屏唤醒特征");
        add(discoveryCard, scanStatus, 0);

        LinearLayout scanActions = row();
        Button rescanButton = button("扫描附近蓝牙 (12秒)", null);
        scanActions.addView(rescanButton, new LinearLayout.LayoutParams(0, -2, 1));
        Button openOfficialButton = button("打开" + app.brand.name + " App", this::openOfficialApp);
        LinearLayout.LayoutParams officialParams = new LinearLayout.LayoutParams(-2, -2);
        officialParams.setMarginStart(dp(8));
        scanActions.addView(openOfficialButton, officialParams);
        add(discoveryCard, scanActions, 8);

        LinearLayout candidateList = column();
        add(discoveryCard, candidateList, 8);
        add(content, discoveryCard, 8);

        // Section 2: Matching rule & manual input
        add(content, heading("2. 钥匙识别规则（可手动填写或微调）"), 16);
        LinearLayout ruleCard = surface();

        int exactId = View.generateViewId();
        int prefixId = View.generateViewId();
        int addressId = View.generateViewId();
        RadioGroup modeGroup = new RadioGroup(dialogs.context());
        modeGroup.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton exactRadio = createModeRadio(GenericKeyProfile.MatchMode.EXACT_NAME.label, exactId);
        RadioButton prefixRadio = createModeRadio(GenericKeyProfile.MatchMode.NAME_PREFIX.label, prefixId);
        RadioButton addressRadio = createModeRadio(GenericKeyProfile.MatchMode.ADDRESS_ONLY.label, addressId);
        modeGroup.addView(exactRadio, new RadioGroup.LayoutParams(0, -2, 1f));
        modeGroup.addView(prefixRadio, new RadioGroup.LayoutParams(0, -2, 1f));
        modeGroup.addView(addressRadio, new RadioGroup.LayoutParams(0, -2, 1f));
        switch (selectedMode) {
            case EXACT_NAME -> exactRadio.setChecked(true);
            case NAME_PREFIX -> prefixRadio.setChecked(true);
            case ADDRESS_ONLY -> addressRadio.setChecked(true);
        }
        add(ruleCard, modeGroup, 0);

        add(ruleCard, label("蓝牙名称 / 前缀"), 8);
        EditText nameInput = styledInput(existing.keyName(), adapter.nameHint(), 48);
        add(ruleCard, nameInput, 4);

        add(ruleCard, label(adapter.requiresMacAddress()
                ? "钥匙蓝牙 MAC 地址（当前品牌专有测距引擎必填）"
                : "钥匙蓝牙 MAC 地址（名称/前缀模式下可选）"), 10);
        EditText addressInput = styledInput(existing.address(), "如 AA:BB:CC:DD:EE:FF", 17);
        add(ruleCard, addressInput, 4);
        if (!adapter.ruleNote().isEmpty()) {
            add(ruleCard, summary(adapter.ruleNote()), 6);
        }

        TextView featureBadge = summary("");
        add(ruleCard, featureBadge, 6);
        TextView livePreview = label("");
        add(ruleCard, livePreview, 6);
        add(content, ruleCard, 8);

        // Section 3: Optional associated Car Infotainment/Audio Bluetooth
        add(content, heading("3. 可选关联车机蓝牙（防车内误锁 & 离车辅助）"), 16);
        LinearLayout audioCard = surface();
        add(audioCard, summary(adapter.audioSectionSummary()), 0);
        TextView audioSummary = label("");
        add(audioCard, audioSummary, 8);

        LinearLayout audioActions = row();
        Button pickAudioButton = button("选择已配对车机蓝牙", null);
        audioActions.addView(pickAudioButton, new LinearLayout.LayoutParams(0, -2, 1));
        Button clearAudioButton = button("清除", null);
        LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(-2, -2);
        clearParams.setMarginStart(dp(8));
        audioActions.addView(clearAudioButton, clearParams);
        add(audioCard, audioActions, 8);
        View departureOptions = departurePicker.build();
        add(audioCard, departureOptions, 12);
        add(content, audioCard, 8);

        Runnable updateRulePreview = () -> {
            boolean addressOnly = selectedMode == GenericKeyProfile.MatchMode.ADDRESS_ONLY;
            nameInput.setEnabled(!addressOnly);
            nameInput.setAlpha(addressOnly ? 0.5f : 1.0f);
            GenericKeyProfile draft = buildDraftProfile(nameInput, addressInput);
            if (adapter.hasScreenOffHardwareNote() && (!capturedServiceUuid.isEmpty() || capturedManufacturerId >= 0)) {
                List<String> feats = new ArrayList<>(2);
                if (!capturedServiceUuid.isEmpty()) {
                    feats.add("UUID " + capturedServiceUuid.substring(0, Math.min(8, capturedServiceUuid.length())));
                }
                if (capturedManufacturerId >= 0) {
                    feats.add(String.format(Locale.ROOT, "厂商 0x%04X", capturedManufacturerId));
                }
                featureBadge.setText("已捕获息屏唤醒特征：" + String.join(" / ", feats));
                featureBadge.setVisibility(View.VISIBLE);
            } else {
                featureBadge.setVisibility(View.GONE);
            }

            if (adapter.requiresMacAddress() && draft.activeScanAddress().isEmpty()) {
                livePreview.setText("实时校验：请点选扫描到的设备或填写有效的蓝牙 MAC 地址");
            } else if (!draft.isValid()) {
                livePreview.setText("实时校验：请填写至少 2 个字符的蓝牙名称/前缀，或有效的蓝牙 MAC 地址");
            } else {
                KeySetupAdvisor.MergedBleCandidate hit = findMatchingCandidate(draft);
                if (hit != null) {
                    int effRssi = hit.effectiveRssi();
                    String sig = hit.connectedGatt()
                            ? (effRssi > -127 && effRssi < 0
                                    ? "（当前已连接 · " + effRssi + " dBm）" : "（当前已连接）")
                            : (effRssi > -127 && effRssi < 0
                                    ? (" · " + KeySetupAdvisor.shortMeterHint(effRssi) + " (" + effRssi + " dBm)")
                                    : ((hit.bonded() || hit.companionBonded()) ? "（本机已配对）" : ""));
                    GenericKeyProfile enrichedPreview = enrichDraftFromUniqueCandidate(
                            draft, sortedCandidates(draft.address()));
                    String filterNote = needsExplicitCandidateSelectionWarning(draft, enrichedPreview)
                            ? " · 尚未锁定本车 MAC，请点击上方设备确认本车，否则不会参与测距"
                            : (adapter.hasScreenOffHardwareNote() && enrichedPreview.hasScreenOffHardwareFilter()
                                    ? " · 息屏硬件过滤已就绪" : "");
                    livePreview.setText("实时校验：已命中「" + hit.displayTitle("未命名蓝牙设备") + "」" + sig + filterNote);
                } else if (adapter.requiresMacAddress()) {
                    livePreview.setText("实时校验：MAC 地址有效，可直接保存并绑定");
                } else if (draft.hasScreenOffHardwareFilter()) {
                    livePreview.setText("实时校验：规则有效 · 息屏硬件过滤已就绪（靠近车辆即可生效）");
                } else {
                    livePreview.setText("实时校验：纯前缀未附带 MAC/广播特征，建议在车旁扫描并点选一次设备");
                }
            }

            departureOptions.setVisibility(selectedCarAudioAddress.isEmpty() ? View.GONE : View.VISIBLE);
            if (selectedCarAudioAddress.isEmpty()) {
                audioSummary.setText("当前关联：未关联（仅按无感钥匙距离判断）");
                clearAudioButton.setVisibility(View.GONE);
            } else {
                String tail = selectedCarAudioAddress.substring(selectedCarAudioAddress.length() - 5);
                String title = selectedCarAudioName.isEmpty() ? "车载蓝牙" : selectedCarAudioName;
                audioSummary.setText("当前关联：" + title + "（尾号 " + tail + " · 连接时防误锁）");
                clearAudioButton.setVisibility(View.VISIBLE);
            }
        };

        Runnable[] renderCandidatesRef = new Runnable[1];
        Runnable renderCandidates = () -> {
            candidateList.removeAllViews();
            String preferredAddr = addressInput.getText() == null ? "" : addressInput.getText().toString();
            List<KeySetupAdvisor.MergedBleCandidate> sorted = sortedCandidates(preferredAddr);
            if (sorted.isEmpty()) {
                add(candidateList, summary(scanning
                        ? "正在搜索附近的低功耗蓝牙广播，请靠近车辆或打开官方 App 蓝牙钥匙…"
                        : "暂未发现候选设备，可点「扫描附近蓝牙」或直接在下方手动填写。"), 2);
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
                LinearLayout itemRow = candidateRow(item, () -> {
                    capturedServiceUuid = item.serviceUuid();
                    capturedManufacturerId = item.manufacturerId();
                    confirmedAddresses = item.address();
                    addressInput.setText(item.address());
                    if (item.name() != null && !item.name().isBlank()) {
                        nameInput.setText(item.name().trim());
                        if (selectedMode == GenericKeyProfile.MatchMode.ADDRESS_ONLY) {
                            selectedMode = GenericKeyProfile.MatchMode.EXACT_NAME;
                            exactRadio.setChecked(true);
                        }
                    } else {
                        selectedMode = GenericKeyProfile.MatchMode.ADDRESS_ONLY;
                        addressRadio.setChecked(true);
                    }
                    capturedServiceUuid = item.serviceUuid();
                    capturedManufacturerId = item.manufacturerId();
                    confirmedAddresses = item.address();
                    updateRulePreview.run();
                });
                add(candidateList, itemRow, pos == 0 ? 0 : 6);
            }
            int remaining = sorted.size() - visibleIndices.size();
            if (remaining > 0) {
                Button showMore = button("展开其余 " + remaining + " 个蓝牙设备 ›", () -> {
                    showAllCandidates = true;
                    if (renderCandidatesRef[0] != null) renderCandidatesRef[0].run();
                });
                add(candidateList, showMore, 6);
            }
        };
        renderCandidatesRef[0] = renderCandidates;

        modeGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == prefixId) {
                selectedMode = GenericKeyProfile.MatchMode.NAME_PREFIX;
            } else if (checkedId == addressId) {
                selectedMode = GenericKeyProfile.MatchMode.ADDRESS_ONLY;
            } else {
                selectedMode = GenericKeyProfile.MatchMode.EXACT_NAME;
            }
            updateRulePreview.run();
        });

        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String typedAddr = GenericKeyProfile.normalizeMac(addressInput.getText().toString());
                if (typedAddr.isEmpty() || (!confirmedAddresses.isEmpty() && !confirmedAddresses.equalsIgnoreCase(typedAddr))) {
                    confirmedAddresses = typedAddr;
                }
                KeySetupAdvisor.MergedBleCandidate mergedKnown = findMergedCandidateByAddress(typedAddr);
                if (mergedKnown != null) {
                    capturedServiceUuid = mergedKnown.serviceUuid();
                    capturedManufacturerId = mergedKnown.manufacturerId();
                } else {
                    DiscoveredKeyCandidate known = typedAddr.isEmpty() ? null : candidatesByMac.get(typedAddr);
                    if (known != null) {
                        capturedServiceUuid = known.serviceUuid();
                        capturedManufacturerId = known.manufacturerId();
                    }
                }
                updateRulePreview.run();
            }
        };
        nameInput.addTextChangedListener(watcher);
        addressInput.addTextChangedListener(watcher);

        pickAudioButton.setOnClickListener(v -> showCarAudioPicker(updateRulePreview));
        clearAudioButton.setOnClickListener(v -> {
            selectedCarAudioAddress = "";
            selectedCarAudioName = "";
            updateRulePreview.run();
        });

        rescanButton.setOnClickListener(v -> startLiveScan(scanStatus, rescanButton, renderCandidates, updateRulePreview));

        seedConnectedAndBondedCandidates();
        renderCandidates.run();
        updateRulePreview.run();

        ScrollView scroll = scroll(content);
        AlertDialog dialog = dialogs.builder()
                .setTitle("高级手动配置 · " + app.brand.name + "无感钥匙")
                .setView(scroll)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存并绑定", null)
                .create();

        dialog.setOnShowListener(shown -> {
            Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            save.setOnClickListener(v -> {
                GenericKeyProfile draft = buildDraftProfile(nameInput, addressInput);
                String rawMac = addressInput.getText().toString().trim();
                if (!rawMac.isEmpty() && !GenericKeyProfile.isValidMac(rawMac)) {
                    Toast.makeText(activity, "MAC 地址格式无效，请按 AA:BB:CC:DD:EE:FF 填写或留空", Toast.LENGTH_LONG).show();
                    return;
                }
                if (!draft.isValid()) {
                    Toast.makeText(activity, "请填写至少 2 个字符的蓝牙名称/前缀，或填写有效 MAC 地址", Toast.LENGTH_LONG).show();
                    return;
                }
                if (app.brand != expectedBrand || !departurePicker.current(app)) {
                    stopLiveScan();
                    Toast.makeText(activity, "当前车辆已切换，请重新打开配置", Toast.LENGTH_LONG).show();
                    dialog.dismiss();
                    return;
                }
                if (adapter.requiresMacAddress() && draft.activeScanAddress().isEmpty()) {
                    Toast.makeText(activity, "当前品牌需要有效的蓝牙 MAC 地址，请先点选设备或填写 MAC", Toast.LENGTH_LONG).show();
                    return;
                }
                if (!app.isArmed()) {
                    stopLiveScan();
                    Toast.makeText(activity, "请先在首页开启「允许车控」后再保存绑定", Toast.LENGTH_LONG).show();
                    return;
                }
                if (adapter.hasScreenOffHardwareNote() && !draft.hasScreenOffHardwareFilter()) {
                    draft = enrichDraftFromUniqueCandidate(draft, sortedCandidates(draft.address()));
                }
                boolean keepExisting = existing.isValid();
                String error = adapter.saveAndBind(draft, keepExisting);
                if (error != null) {
                    Toast.makeText(activity, error, Toast.LENGTH_LONG).show();
                    return;
                }
                if (draft.hasCarAudio()) departurePicker.save(app);
                String notice = (app.brand == BrandConfig.GALAXY && app.loadedCarKey() != null)
                        ? app.loadedCarKey().status()
                        : (app.brand == BrandConfig.LYNKCO ? app.lynkKey.status() : app.genericKey.status());
                Toast.makeText(activity, (notice == null || notice.isEmpty()) ? "已保存无感钥匙配置" : notice, Toast.LENGTH_SHORT).show();
                dialog.dismiss();
                if (onBound != null) onBound.run();
            });
            startLiveScan(scanStatus, rescanButton, renderCandidates, updateRulePreview);
        });

        dialog.setOnDismissListener(dismissed -> stopLiveScan());
        dialog.show();
        return dialog;
    }

    private GenericKeyProfile buildDraftProfile(EditText nameInput, EditText addressInput) {
        String name = selectedMode == GenericKeyProfile.MatchMode.ADDRESS_ONLY
                ? "" : nameInput.getText().toString().trim();
        String addr = GenericKeyProfile.normalizeMac(addressInput.getText().toString());
        return new GenericKeyProfile(
                addr,
                name,
                selectedMode,
                capturedServiceUuid,
                capturedManufacturerId,
                addr.isEmpty() ? "" : (confirmedAddresses.isEmpty() ? addr : confirmedAddresses),
                selectedCarAudioAddress,
                selectedCarAudioName);
    }

    static boolean needsExplicitCandidateSelectionWarning(GenericKeyProfile draft, GenericKeyProfile enrichedPreview) {
        return draft != null
                && draft.matchMode() == GenericKeyProfile.MatchMode.NAME_PREFIX
                && !draft.hasScreenOffHardwareFilter()
                && (enrichedPreview == null || !enrichedPreview.hasScreenOffHardwareFilter());
    }

    static GenericKeyProfile enrichDraftFromUniqueCandidate(
            GenericKeyProfile draft,
            List<KeySetupAdvisor.MergedBleCandidate> candidates) {
        if (draft == null || !draft.isValid() || draft.hasScreenOffHardwareFilter()
                || candidates == null || candidates.isEmpty()) {
            return draft;
        }
        KeySetupAdvisor.MergedBleCandidate unique = null;
        for (KeySetupAdvisor.MergedBleCandidate candidate : candidates) {
            if (candidate == null) continue;
            String primaryAddr = GenericKeyProfile.normalizeMac(candidate.address());
            boolean matched = !primaryAddr.isEmpty()
                    && !draft.isCarAudioAddress(primaryAddr)
                    && draft.matchesAdvertisement(primaryAddr, candidate.name());
            if (!matched) {
                for (String comp : candidate.companionAddresses()) {
                    String normComp = GenericKeyProfile.normalizeMac(comp);
                    if (!normComp.isEmpty()
                            && !draft.isCarAudioAddress(normComp)
                            && draft.matchesAdvertisement(normComp, candidate.name())) {
                        matched = true;
                        break;
                    }
                }
            }
            if (matched) {
                if (unique != null && !unique.address().equalsIgnoreCase(candidate.address())) {
                    return draft;
                }
                unique = candidate;
            }
        }
        if (unique == null) return draft;
        String confirmedPrimary = GenericKeyProfile.normalizeMac(unique.address());
        if (confirmedPrimary.isEmpty()
                || draft.isCarAudioAddress(confirmedPrimary)
                || (!unique.connectedGatt() && !unique.bonded())) {
            return draft;
        }
        return draft.withLearnedObservation(
                confirmedPrimary, unique.serviceUuid(), unique.manufacturerId());
    }

    private KeySetupAdvisor.MergedBleCandidate findMatchingCandidate(GenericKeyProfile draft) {
        for (KeySetupAdvisor.MergedBleCandidate candidate : sortedCandidates(draft.address())) {
            if (draft.matchesAdvertisement(candidate.address(), candidate.name())) {
                return candidate;
            }
            for (String comp : candidate.companionAddresses()) {
                if (draft.matchesAdvertisement(comp, candidate.name())) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private KeySetupAdvisor.MergedBleCandidate findMergedCandidateByAddress(String normalizedAddr) {
        if (normalizedAddr == null || normalizedAddr.isEmpty()) return null;
        for (KeySetupAdvisor.MergedBleCandidate candidate : sortedCandidates(normalizedAddr)) {
            if (candidate.matchesAddress(normalizedAddr)) {
                return candidate;
            }
        }
        return null;
    }

    private List<KeySetupAdvisor.MergedBleCandidate> sortedCandidates(String preferredAddress) {
        List<KeySetupAdvisor.RawBleCandidate> raw = new ArrayList<>(candidatesByMac.size());
        for (DiscoveredKeyCandidate c : candidatesByMac.values()) {
            if (!selectedCarAudioAddress.isEmpty() && selectedCarAudioAddress.equalsIgnoreCase(c.address())) {
                continue;
            }
            raw.add(new KeySetupAdvisor.RawBleCandidate(
                    c.address(), c.name(), c.rssi(), c.connectedGatt(), c.bonded(),
                    c.serviceUuid(), c.manufacturerId()));
        }
        return KeySetupAdvisor.mergeSameVehicleCandidates(expectedBrand, raw, preferredAddress);
    }

    @SuppressLint("MissingPermission")
    private void seedConnectedAndBondedCandidates() {
        long now = System.currentTimeMillis();
        seededBondedAddresses.clear();
        CarKeyConnections gattSnapshot = CarKeyConnections.readFresh(activity);
        for (GalaxyKeyPeer peer : gattSnapshot.peers()) {
            if (!peer.lowEnergy()) continue;
            String addr = GenericKeyProfile.normalizeMac(peer.address());
            if (addr.isEmpty()) continue;
            String name = GenericKeyBroadcastParser.cleanDecodedName(peer.name());
            if (!name.isEmpty()) nameCache.resolve(addr, name, null, null);
            DiscoveredKeyCandidate prev = candidatesByMac.get(addr);
            candidatesByMac.put(addr, new DiscoveredKeyCandidate(
                    addr,
                    !name.isEmpty() ? name : (prev == null ? "" : prev.name()),
                    prev != null ? prev.rssi() : -127,
                    true,
                    prev != null && prev.bonded(),
                    prev != null ? prev.serviceUuid() : "",
                    prev != null ? prev.manufacturerId() : GenericKeyProfile.NO_MANUFACTURER_ID,
                    now));
        }

        if (!GenericKeyCarAudioMonitor.canConnectBluetooth(activity)) return;
        BluetoothManager manager = activity.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null || !adapter.isEnabled()) return;
        try {
            var bonded = adapter.getBondedDevices();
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
                DiscoveredKeyCandidate prev = candidatesByMac.get(addr);
                boolean activeLink = (prev != null && prev.connectedGatt())
                        || BleCarTransport.isLowEnergyDeviceConnected(manager, dev);
                candidatesByMac.put(addr, new DiscoveredKeyCandidate(
                        addr,
                        (prev != null && !prev.name().isEmpty()) ? prev.name() : name,
                        prev != null ? prev.rssi() : -127,
                        activeLink,
                        true,
                        prev != null ? prev.serviceUuid() : "",
                        prev != null ? prev.manufacturerId() : GenericKeyProfile.NO_MANUFACTURER_ID,
                        now));
            }
        } catch (SecurityException | IllegalStateException ignored) {
        }
    }

    @SuppressLint("MissingPermission")
    private void startLiveScan(TextView scanStatus, Button rescanButton,
                               Runnable renderCandidates, Runnable updatePreview) {
        stopLiveScan();
        if (app.brand != expectedBrand || !app.isArmed()) {
            scanStatus.setText("当前品牌已切换或车控授权已关闭，已停止扫描");
            return;
        }
        seedConnectedAndBondedCandidates();
        renderCandidates.run();
        if (GalaxyKeyScan.missingPermissions(activity).length != 0) {
            scanStatus.setText("缺少附近设备扫描权限，请先授权或直接手动填写名称/MAC");
            return;
        }
        BluetoothManager manager = activity.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            scanStatus.setText("手机蓝牙未开启，请开启蓝牙后重新扫描");
            return;
        }
        BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            scanStatus.setText("当前系统暂无法启动低功耗蓝牙扫描，可直接手动输入规则");
            return;
        }

        ScanCallback callback = new ScanCallback() {
            @Override public void onScanResult(int callbackType, ScanResult result) {
                if (activeScanCallback != this || result == null || result.getDevice() == null) return;
                if (activity.isFinishing() || app.brand != expectedBrand || !app.isArmed()) {
                    main.post(() -> {
                        stopLiveScan();
                        rescanButton.setText("重新扫描 (12秒)");
                        scanStatus.setText("品牌已切换或授权已关闭，已自动停止扫描");
                    });
                    return;
                }
                String addr;
                try {
                    addr = GenericKeyProfile.normalizeMac(result.getDevice().getAddress());
                } catch (SecurityException denied) {
                    return;
                }
                if (addr.isEmpty()) return;
                DiscoveredKeyCandidate prev = candidatesByMac.get(addr);
                boolean isBonded = seededBondedAddresses.contains(addr) || (prev != null && prev.bonded());
                boolean isConnected = prev != null && prev.connectedGatt();
                int rssi = result.getRssi();
                boolean allowSystemName = GenericKeyBroadcastParser.shouldAllowWizardSystemNameLookup(
                        isConnected, isBonded, rssi, WEAK_UNNAMED_NOISE_DBM);
                GenericKeyBroadcastParser.ParsedAd parsed = GenericKeyBroadcastParser.parseScanResult(
                        result, nameCache, allowSystemName);
                String mergedName = !parsed.name().isEmpty() ? parsed.name() : (prev == null ? "" : prev.name());
                // Skip unnamed far background noise (-82 dBm or weaker) unless already connected/bonded.
                if (mergedName.isEmpty() && !isConnected && !isBonded && rssi < WEAK_UNNAMED_NOISE_DBM) {
                    return;
                }
                String mergedUuid = !parsed.firstServiceUuid().isEmpty()
                        ? parsed.firstServiceUuid() : (prev == null ? "" : prev.serviceUuid());
                int mergedMfg = parsed.firstManufacturerId() >= 0
                        ? parsed.firstManufacturerId()
                        : (prev == null ? GenericKeyProfile.NO_MANUFACTURER_ID : prev.manufacturerId());
                candidatesByMac.put(addr, new DiscoveredKeyCandidate(
                        addr,
                        mergedName,
                        result.getRssi(),
                        isConnected,
                        isBonded,
                        mergedUuid,
                        mergedMfg,
                        System.currentTimeMillis()));

                long now = System.currentTimeMillis();
                if (now - lastListRefreshAtMs >= UI_REFRESH_THROTTLE_MS) {
                    lastListRefreshAtMs = now;
                    main.post(() -> {
                        if (!scanning) return;
                        renderCandidates.run();
                        updatePreview.run();
                    });
                }
            }

            @Override public void onScanFailed(int errorCode) {
                main.post(() -> {
                    stopLiveScan();
                    rescanButton.setText("重新扫描 (12秒)");
                    scanStatus.setText("扫描受限（错误码 " + errorCode + "），请稍后重试或手动填写");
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
            rescanButton.setText("正在扫描…");
            scanStatus.setText("正在实时扫描附近蓝牙广播（12秒后自动停止，按信号从强到弱排序）");
            Runnable timeoutTask = new Runnable() {
                @Override public void run() {
                    if (activeStopTimeout != this || !scanning) return;
                    stopLiveScan();
                    rescanButton.setText("重新扫描 (12秒)");
                    scanStatus.setText("本轮扫描已完成，点击设备即可填入规则");
                    renderCandidates.run();
                    updatePreview.run();
                }
            };
            this.activeStopTimeout = timeoutTask;
            main.postDelayed(timeoutTask, SCAN_DURATION_MS);
        } catch (RuntimeException unavailable) {
            stopLiveScan();
            scanStatus.setText("蓝牙扫描启动失败，可直接从已连接列表选择或手动输入");
        }
    }

    @SuppressLint("MissingPermission")
    private void stopLiveScan() {
        if (activeStopTimeout != null) {
            main.removeCallbacks(activeStopTimeout);
            activeStopTimeout = null;
        }
        scanning = false;
        ScanCallback cb = activeScanCallback;
        BluetoothLeScanner scanner = activeScanner;
        activeScanCallback = null;
        activeScanner = null;
        if (scanner != null && cb != null) {
            try {
                scanner.stopScan(cb);
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void showCarAudioPicker(Runnable onUpdated) {
        List<GenericKeyCarAudioMonitor.BondedCandidate> bonded =
                GenericKeyCarAudioMonitor.listBondedCarAudioCandidates(activity);
        LinearLayout box = column();
        add(box, summary("选择手机已配对的车载音乐或通话蓝牙。也可在下方输入车机蓝牙 MAC。\n"
                + GenericKeyCarAudioMonitor.bindingSectionNotice()), 0);

        EditText manualMac = styledInput(selectedCarAudioAddress, "车机蓝牙 MAC（如 11:22:33:44:55:66）", 17);
        EditText manualName = styledInput(selectedCarAudioName, "车机蓝牙名称（可选，仅用于展示）", 32);

        AlertDialog picker = dialogs.builder()
                .setTitle("关联车机蓝牙")
                .setView(scroll(box))
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                    String typedMac = manualMac.getText().toString().trim();
                    if (typedMac.isEmpty()) {
                        selectedCarAudioAddress = "";
                        selectedCarAudioName = "";
                    } else if (!GenericKeyProfile.isValidMac(typedMac)) {
                        Toast.makeText(activity, "车机蓝牙 MAC 格式无效", Toast.LENGTH_SHORT).show();
                        return;
                    } else {
                        selectedCarAudioAddress = GenericKeyProfile.normalizeMac(typedMac);
                        selectedCarAudioName = manualName.getText().toString().trim();
                    }
                    onUpdated.run();
                })
                .create();

        if (bonded.isEmpty()) {
            add(box, label("暂未读取到已配对的经典/双模车载蓝牙，请先在手机系统蓝牙中与车机配对，或在下方手动输入："), 10);
        } else {
            add(box, heading("已配对蓝牙设备（点选即关联）"), 10);
            for (GenericKeyCarAudioMonitor.BondedCandidate item : bonded) {
                Button rowBtn = button(item.displayLabel(), () -> {
                    selectedCarAudioAddress = item.address();
                    selectedCarAudioName = item.name();
                    onUpdated.run();
                    picker.dismiss();
                });
                add(box, rowBtn, 6);
            }
        }
        add(box, heading("手动输入或微调车机蓝牙"), 14);
        add(box, manualName, 6);
        add(box, manualMac, 6);
        picker.show();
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

    private LinearLayout candidateRow(KeySetupAdvisor.MergedBleCandidate item, Runnable onClick) {
        LinearLayout row = column();
        int ripple = (dialogs.palette().accent() & 0x00ffffff) | 0x26000000;
        row.setBackground(new RippleDrawable(
                ColorStateList.valueOf(ripple),
                new SquircleDrawable(
                        dialogs.palette().control(), dialogs.palette().border(), dp(15), Math.max(1f, dp(1))),
                new SquircleDrawable(Color.WHITE, 0, dp(15), 0f)));
        row.setPadding(dp(13), dp(10), dp(13), dp(10));
        row.setClickable(true);
        row.setFocusable(true);
        HandheldMotion.attachSpringPress(row);
        row.setOnClickListener(v -> onClick.run());

        TextView title = new TextView(dialogs.context());
        title.setText(item.displayTitle("未命名蓝牙设备"));
        title.setTextSize(14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(dialogs.palette().ink());
        row.addView(title);

        TextView sub = summary(item.manualPickerSubtitle(expectedBrand));
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
        subParams.topMargin = dp(2);
        row.addView(sub, subParams);
        return row;
    }

    private RadioButton createModeRadio(String text, int id) {
        RadioButton rb = new RadioButton(dialogs.context());
        rb.setId(id);
        rb.setText(text);
        rb.setTextSize(13);
        rb.setTextColor(dialogs.palette().ink());
        rb.setButtonTintList(ColorStateList.valueOf(dialogs.palette().accent()));
        return rb;
    }

    private EditText styledInput(String initial, String hint, int maxLen) {
        EditText input = new EditText(dialogs.context());
        input.setSingleLine(true);
        input.setText(initial == null ? "" : initial);
        input.setHint(hint);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLen)});
        dialogs.styleInput(input);
        input.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        return input;
    }

    private ScrollView scroll(View child) {
        ScrollView sv = new ScrollView(dialogs.context());
        sv.addView(child);
        return sv;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(dialogs.context());
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        layout.setPadding(pad, dp(10), pad, dp(6));
        return layout;
    }

    private LinearLayout surface() {
        LinearLayout layout = new LinearLayout(dialogs.context());
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackground(new SquircleDrawable(
                dialogs.palette().control(), dialogs.palette().border(), dp(16), Math.max(1f, dp(1))));
        int pad = dp(13);
        layout.setPadding(pad, pad, pad, pad);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(dialogs.context());
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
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
        view.setGravity(Gravity.START);
        return view;
    }

    private Button button(String text, Runnable action) {
        Button btn = new Button(dialogs.context());
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextSize(13);
        btn.setStateListAnimator(null);
        btn.setTextColor(dialogs.palette().ink());
        int ripple = (dialogs.palette().accent() & 0x00ffffff) | 0x26000000;
        btn.setBackground(new RippleDrawable(
                ColorStateList.valueOf(ripple),
                new SquircleDrawable(
                        dialogs.palette().control(), dialogs.palette().border(), dp(14), Math.max(1f, dp(1))),
                new SquircleDrawable(Color.WHITE, 0, dp(14), 0f)));
        btn.setPadding(dp(13), dp(8), dp(13), dp(8));
        HandheldMotion.attachSpringPress(btn);
        if (action != null) btn.setOnClickListener(v -> action.run());
        return btn;
    }

    private static void add(LinearLayout parent, View child, int topDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        if (topDp > 0) {
            float density = parent.getResources().getDisplayMetrics().density;
            params.topMargin = Math.round(topDp * density);
        }
        parent.addView(child, params);
    }

    private int dp(int value) {
        return Math.round(value * dialogs.context().getResources().getDisplayMetrics().density);
    }
}
