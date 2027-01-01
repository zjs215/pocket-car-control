package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java advisor for the unlisted-brand adaptation feedback flow.
 *
 * <p>Guides car owners to pick the optimal {@code 4×2} / {@code 4×4} official vehicle-control
 * AppWidget instead of {@code 2×2} shortcut cards or non-control auxiliary widgets, audits
 * post-bind {@code .pccsnap.json} snapshots for unlogged/unbound gates or missing control buttons,
 * and compiles sanitized wireframe layout models for visual snapshot previewing.
 */
final class UnlistedWidgetAdvisor {
    private static final Pattern EXPLICIT_GRID_PATTERN = Pattern.compile(
            "(?:^|[^0-9])([1-5])\\s*[xX×_*]\\s*([1-5])(?:$|[^0-9])");
    private static final Pattern ASCII_WORD_PATTERN = Pattern.compile("[A-Z]?[a-z]+|[A-Z]+(?![a-z])|[0-9]+");

    private static final List<String> DAILY_NON_VEHICLE_PACKAGE_PREFIXES = List.of(
            "com.tencent.mm",
            "com.tencent.mobileqq",
            "com.tencent.tim",
            "com.tencent.qqmusic",
            "com.tencent.qqlive",
            "com.tencent.wework",
            "com.tencent.android.qqdownloader",
            "com.eg.android.alipaygphone",
            "com.taobao.",
            "com.tmall.",
            "com.alibaba.android.rimet",
            "com.jingdong.",
            "com.xunmeng.pinduoduo",
            "com.sankuai.meituan",
            "me.ele",
            "com.ss.android.ugc.",
            "com.ss.android.article.",
            "com.smile.gifmaker",
            "com.xingin.xhs",
            "tv.danmaku.bili",
            "com.sina.weibo",
            "com.zhihu.android",
            "com.netease.cloudmusic",
            "com.netease.mail",
            "com.kugou.",
            "com.kuwo.",
            "com.autonavi.minimap",
            "com.baidu.baidumap",
            "com.baidu.searchbox",
            "com.baidu.netdisk",
            "com.quark.browser",
            "com.ucmobile",
            "com.dragon.read",
            "com.wps.moffice",
            "com.android.",
            "com.google.android.",
            "com.miui.",
            "com.xiaomi.market",
            "com.xiaomi.smarthome",
            "com.xiaomi.shop",
            "com.mi.health",
            "com.huawei.hwid",
            "com.huawei.appmarket",
            "com.huawei.health",
            "com.huawei.systemmanager",
            "com.hihonor.",
            "com.heytap.",
            "com.coloros.",
            "com.oppo.",
            "com.bbk.",
            "com.vivo."
    );

    private static final List<String> VEHICLE_CN_TOKENS = List.of(
            "汽车", "车控", "控车", "车联", "智行", "出行", "电动", "摩托", "机车", "新能源",
            "车主", "车钥匙", "爱车", "车辆", "续航", "车锁", "寻车", "尾门", "座桶",
            "大众", "与众", "丰田", "本田", "日产", "马自达", "现代", "起亚", "宝马", "奥迪",
            "奔驰", "别克", "雪佛兰", "凯迪拉克", "安吉星", "福特", "林肯", "沃尔沃", "保时捷",
            "路虎", "捷豹", "雷克萨斯", "斯巴鲁", "标致", "雪铁龙", "奇瑞", "星途", "捷途",
            "吉利", "银河", "领克", "极氪", "几何", "长安", "引力域", "深蓝", "启源", "阿维塔",
            "长城", "哈弗", "坦克", "魏牌", "欧拉", "比亚迪", "腾势", "方程豹", "仰望",
            "广汽", "埃安", "昊铂", "传祺", "上汽", "荣威", "名爵", "智己", "飞凡", "五菱", "宝骏",
            "一汽", "红旗", "奔腾", "东风", "岚图", "奕派", "猛士", "风神", "风行", "纳米",
            "北汽", "北京越野", "极狐", "享界", "问界", "智界", "尊界", "尚界", "鸿蒙智行", "乾崑",
            "蔚来", "乐道", "萤火虫", "小鹏", "理想", "零跑", "哪吒", "极石", "极越", "小米汽车",
            "赛力斯", "蓝电", "江淮", "江铃", "凯翼", "东南", "海马", "创维汽车",
            "九号", "小牛", "雅迪", "台铃", "爱玛", "绿源", "新日", "小刀", "金箭", "立马",
            "五星钻豹", "春风", "钱江", "豪爵", "无极", "光阳", "三阳", "新大洲", "五羊", "宗申", "赛科龙"
    );

    private static final Set<String> VEHICLE_ASCII_WORDS = Set.of(
            "car", "cars", "carwidget", "caranywhere", "auto", "vehicle", "motor", "moto",
            "iov", "tsp", "telematics", "onstar", "shanghaionstar", "bmw", "audi", "audisuper",
            "volkswagen", "vw", "dsso", "dssomobile", "unyx", "toyota", "fawtoyota",
            "honda", "hondaiov", "sundiro", "sundirohonda", "cyclone", "jczy", "hyptec", "nissan", "nissaniov", "ford", "lincoln",
            "hyundai", "bluelink", "kia", "uvo", "mazda", "subaru", "peugeot", "citroen",
            "porsche", "lexus", "jaguar", "landrover", "lotus", "polestar", "smart",
            "rox", "roxmotor", "aito", "seres", "changan", "chery", "geely", "zeekr",
            "lynk", "lynkco", "byd", "gwm", "nio", "onvo", "xpeng", "lixiang", "leapmotor",
            "avatr", "deepal", "arcfox", "voyah", "hongqi", "bestune", "wuling", "baojun",
            "roewe", "zhiji", "ninebot", "niu", "yadea", "tailg", "jinjian", "sunra", "aima"
    );

    private static final List<String> NON_CONTROL_CN_TOKENS = List.of(
            "充电站", "附近电站", "找桩", "电站", "场站", "超充站",
            "资讯", "新闻", "头条", "社区", "车友圈", "发现", "话题",
            "商城", "好物", "精品", "积分", "签到", "活动", "福利",
            "日历", "日程", "纪念日", "天气", "时钟", "音乐", "播客", "电台",
            "扫一扫", "付款码", "乘车码", "客服", "道路救援", "壁纸", "相册"
    );

    private static final Set<String> NON_CONTROL_ASCII_WORDS = Set.of(
            "station", "stations", "mall", "shop", "community", "news", "feed",
            "calendar", "weather", "music", "podcast", "clock", "deskclock", "alarmclock", "scan"
    );

    private static final List<String> CONTROL_OR_OVERVIEW_CN_TOKENS = List.of(
            "车控", "控车", "控制", "概览", "车辆状态", "车况", "爱车", "全功能"
    );

    private static final Set<String> CONTROL_OR_OVERVIEW_ASCII_WORDS = Set.of(
            "control", "quickcontrol", "overview", "carwidget", "remote"
    );

    private static final List<String> UNLOGGED_OR_UNBOUND_TOKENS = List.of(
            "no_login", "nologin", "unlogin", "not_login", "login_layout", "ll_login",
            "unbound", "no_car", "nocar", "empty_car", "bind_car", "guest",
            "未登录", "请登录", "去登录", "立即登录", "登录账号",
            "未绑车", "未绑定", "绑定车辆", "绑定爱车", "添加爱车", "暂无车辆"
    );

    private UnlistedWidgetAdvisor() {}

    enum Tier {
        RECOMMENDED,
        CANDIDATE,
        SUBOPTIMAL_MINI,
        NON_CONTROL,
        KNOWN_BRAND,
        SYSTEM_OR_DAILY
    }

    enum PickerFilter {
        RECOMMENDED_FOCUS("推荐车控卡"),
        ALL_UNLISTED("全部未收录"),
        ALL_INSTALLED("含已支持/系统");

        final String label;

        PickerFilter(String label) {
            this.label = label;
        }
    }

    enum AuditLevel {
        READY,
        CAUTION,
        NEEDS_ATTENTION
    }

    enum CheckStatus {
        PASS,
        WARN,
        INFO
    }

    record GridSpec(int cols, int rows, int widthDp, int heightDp) {
        String gridBadge() {
            return cols + "×" + rows;
        }

        String dimensionSummary() {
            if (widthDp > 0 && heightDp > 0) {
                return gridBadge() + " · " + widthDp + "×" + heightDp + "dp";
            }
            return gridBadge();
        }

        boolean isFullControlSize() {
            return cols >= 3 && rows >= 2;
        }

        boolean isLargeOverviewSize() {
            return cols >= 4 && rows >= 3;
        }

        boolean isMiniCard() {
            return cols <= 2 || rows <= 1;
        }

        int recommendedHostHeightDp() {
            if (rows >= 4 || heightDp >= 260) return 320;
            if (rows == 3 || heightDp >= 195) return 244;
            return 172;
        }
    }

    record CandidateInput(
            int index,
            String appLabel,
            String widgetLabel,
            String packageName,
            String providerClass,
            String initialLayout,
            int minWidthPx,
            int minHeightPx,
            int targetCellWidth,
            int targetCellHeight,
            float density,
            boolean hasConfigure,
            boolean hasPreviewImage,
            boolean hasPreviewLayout,
            boolean knownBrand,
            String knownBadgeTag,
            boolean systemApp
    ) {
        String displayTitle() {
            String app = appLabel == null ? "" : appLabel.trim();
            String wid = widgetLabel == null ? "" : widgetLabel.trim();
            if (app.isEmpty()) return wid;
            if (wid.isEmpty() || wid.equalsIgnoreCase(app)) return app;
            return app + " · " + wid;
        }
    }

    record CandidateAdvice(
            int index,
            GridSpec grid,
            Tier tier,
            String badgeText,
            String guidanceReason,
            boolean vehicleLikely,
            int siblingCount,
            int recommendedSiblingIndex,
            String recommendedSiblingTitle
    ) {
        boolean hasBetterSibling() {
            return recommendedSiblingIndex >= 0 && recommendedSiblingIndex != index;
        }

        boolean shouldWarnBeforeBind() {
            return hasBetterSibling() && (tier == Tier.SUBOPTIMAL_MINI || tier == Tier.NON_CONTROL);
        }

        boolean matchesFilter(PickerFilter filter) {
            PickerFilter f = filter == null ? PickerFilter.ALL_UNLISTED : filter;
            return switch (f) {
                case RECOMMENDED_FOCUS -> tier == Tier.RECOMMENDED
                        || (vehicleLikely && (tier == Tier.CANDIDATE || tier == Tier.SUBOPTIMAL_MINI));
                case ALL_UNLISTED -> tier != Tier.KNOWN_BRAND && tier != Tier.SYSTEM_OR_DAILY;
                case ALL_INSTALLED -> true;
            };
        }
    }

    record CheckItem(String title, String detail, CheckStatus status) {}

    record SnapshotAudit(
            AuditLevel level,
            String headline,
            String actionSuggestion,
            GridSpec grid,
            int frameCount,
            int visibleNodeCount,
            int childClickableCount,
            int telemetryHintCount,
            int iconCount,
            boolean unloggedOrUnavailableGate,
            boolean skeletonOnly,
            boolean zeroChildButtons,
            boolean pureButtonsWithoutTelemetry,
            boolean hasBetterSibling,
            int betterSiblingIndex,
            String betterSiblingTitle,
            List<CheckItem> checks
    ) {
        boolean shouldPromptBeforeSubmit() {
            return level == AuditLevel.NEEDS_ATTENTION
                    || (hasBetterSibling && (zeroChildButtons || grid.isMiniCard()));
        }
    }

    record WireframeNode(
            String id,
            String simpleClass,
            int xPermille,
            int yPermille,
            int wPermille,
            int hPermille,
            boolean clickable,
            boolean unavailableGate,
            boolean heroImagePlaceholder,
            boolean refreshTarget,
            String labelText,
            String iconBase64Png,
            Integer progressPercent
    ) {}

    record WireframeFrame(
            String frameLabel,
            String rootLayout,
            int rootWidthPx,
            int rootHeightPx,
            int visibleNodeCount,
            int childClickableCount,
            int iconCount,
            boolean hasUnavailableGate,
            List<WireframeNode> nodes
    ) {}

    static int pxToDp(int px, float density) {
        if (px <= 0) return 0;
        if (density <= 0f) return px;
        return Math.max(1, Math.round(px / density));
    }

    static Set<String> extractAsciiWords(String... inputs) {
        Set<String> words = new HashSet<>();
        if (inputs == null) return words;
        for (String s : inputs) {
            if (s == null || s.isEmpty()) continue;
            Matcher m = ASCII_WORD_PATTERN.matcher(s);
            while (m.find()) {
                words.add(m.group().toLowerCase(Locale.ROOT));
            }
        }
        return words;
    }

    private static boolean matchesTokens(String combinedLower,
                                         Set<String> asciiWords,
                                         List<String> cnTokens,
                                         Set<String> asciiTargetWords) {
        for (String cn : cnTokens) {
            if (combinedLower.contains(cn)) return true;
        }
        for (String w : asciiWords) {
            if (asciiTargetWords.contains(w)) return true;
        }
        return false;
    }

    static GridSpec resolveGridSpec(int minWidthPx,
                                    int minHeightPx,
                                    int targetCellWidth,
                                    int targetCellHeight,
                                    float density,
                                    String widgetLabel,
                                    String providerClass,
                                    String initialLayout) {
        int widthDp = pxToDp(minWidthPx, density);
        int heightDp = pxToDp(minHeightPx, density);

        if (targetCellWidth > 0 && targetCellHeight > 0) {
            return new GridSpec(
                    clamp(targetCellWidth, 1, 5),
                    clamp(targetCellHeight, 1, 5),
                    widthDp,
                    heightDp);
        }

        int[] explicit = parseExplicitGrid(widgetLabel, initialLayout, providerClass);
        if (explicit != null) {
            int cols = explicit[0];
            int rows = explicit[1];
            if (cols != rows && widthDp > 0 && heightDp > 0) {
                boolean landscapeByDp = widthDp >= heightDp * 1.25f;
                boolean portraitByDp = heightDp >= widthDp * 1.25f;
                if (landscapeByDp && cols < rows) {
                    int tmp = cols;
                    cols = rows;
                    rows = tmp;
                } else if (portraitByDp && cols > rows) {
                    int tmp = cols;
                    cols = rows;
                    rows = tmp;
                }
            }
            return new GridSpec(cols, rows, widthDp, heightDp);
        }

        Set<String> words = extractAsciiWords(widgetLabel, providerClass, initialLayout);
        int cols = dpToCols(widthDp);
        int rows = dpToRows(heightDp);

        if ((words.contains("small") || words.contains("smail") || words.contains("mini"))
                && widthDp > 0 && widthDp < 190 && heightDp < 195) {
            cols = Math.min(cols, 2);
            rows = Math.min(rows, 2);
        } else if ((words.contains("big") || words.contains("large"))
                && heightDp >= 240) {
            cols = Math.max(cols, 4);
            rows = Math.max(rows, 4);
        } else if ((words.contains("middle") || words.contains("mid"))
                && widthDp >= 180 && heightDp < 220) {
            cols = Math.max(cols, 4);
            rows = 2;
        }
        return new GridSpec(cols, rows, widthDp, heightDp);
    }

    private static int[] parseExplicitGrid(String... sources) {
        if (sources == null) return null;
        for (String src : sources) {
            if (src == null || src.isEmpty()) continue;
            Matcher m = EXPLICIT_GRID_PATTERN.matcher(src);
            if (m.find()) {
                int a = Integer.parseInt(m.group(1));
                int b = Integer.parseInt(m.group(2));
                return new int[]{a, b};
            }
        }
        return null;
    }

    private static int dpToCols(int widthDp) {
        if (widthDp <= 0) return 4;
        if (widthDp < 100) return 1;
        if (widthDp < 180) return 2;
        if (widthDp < 235) return 3;
        if (widthDp < 375) return 4;
        return 5;
    }

    private static int dpToRows(int heightDp) {
        if (heightDp <= 0) return 2;
        if (heightDp < 95) return 1;
        if (heightDp < 195) return 2;
        if (heightDp < 270) return 3;
        return 4;
    }

    private static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }

    static boolean isLikelyUnrelatedDailyApp(String packageName, String appLabel) {
        String pkg = packageName == null ? "" : packageName.trim().toLowerCase(Locale.ROOT);
        if (pkg.isEmpty()) return false;
        Set<String> pkgWords = extractAsciiWords(pkg);
        for (String w : pkgWords) {
            if (VEHICLE_ASCII_WORDS.contains(w)) return false;
        }
        for (String prefix : DAILY_NON_VEHICLE_PACKAGE_PREFIXES) {
            if (pkg.equals(prefix) || pkg.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    static boolean isLikelyVehicleCandidate(CandidateInput item) {
        if (item == null || item.systemApp()) return false;
        if (isLikelyUnrelatedDailyApp(item.packageName(), item.appLabel())) return false;
        String combinedLower = (safe(item.appLabel()) + " " + safe(item.widgetLabel()) + " "
                + safe(item.packageName()) + " " + safe(item.providerClass()) + " "
                + safe(item.initialLayout())).toLowerCase(Locale.ROOT);
        Set<String> words = extractAsciiWords(
                item.appLabel(), item.widgetLabel(), item.packageName(),
                item.providerClass(), item.initialLayout());
        return matchesTokens(combinedLower, words, VEHICLE_CN_TOKENS, VEHICLE_ASCII_WORDS);
    }

    static boolean isNonControlAuxiliaryWidget(String widgetLabel, String providerClass, String initialLayout) {
        String combinedLower = (safe(widgetLabel) + " " + safe(providerClass) + " "
                + safe(initialLayout)).toLowerCase(Locale.ROOT);
        Set<String> words = extractAsciiWords(widgetLabel, providerClass, initialLayout);
        if (matchesTokens(combinedLower, words, CONTROL_OR_OVERVIEW_CN_TOKENS, CONTROL_OR_OVERVIEW_ASCII_WORDS)) {
            return false;
        }
        return matchesTokens(combinedLower, words, NON_CONTROL_CN_TOKENS, NON_CONTROL_ASCII_WORDS);
    }

    private static int candidateSuitabilityScore(CandidateInput input, GridSpec grid, boolean nonControl) {
        int score = 0;
        if (!nonControl) score += 120;
        if (grid.isFullControlSize()) score += 80;
        if (grid.cols() >= 4 && grid.rows() >= 2) score += 20;
        if (grid.isLargeOverviewSize()) score += 10;
        if (grid.isMiniCard()) score -= 60;
        String hay = (safe(input.widgetLabel()) + " " + safe(input.providerClass()) + " "
                + safe(input.initialLayout())).toLowerCase(Locale.ROOT);
        Set<String> words = extractAsciiWords(input.widgetLabel(), input.providerClass(), input.initialLayout());
        if (matchesTokens(hay, words, CONTROL_OR_OVERVIEW_CN_TOKENS, CONTROL_OR_OVERVIEW_ASCII_WORDS)) {
            score += 15;
        }
        if (input.hasPreviewImage() || input.hasPreviewLayout()) {
            score += 4;
        }
        return score;
    }

    /**
     * Evaluates and ranks all installed widget providers, pairing smaller {@code 2×2} or auxiliary
     * widgets with their best full-size {@code 4×2}/{@code 4×4} sibling in the same package.
     */
    static List<CandidateAdvice> evaluateCandidates(List<CandidateInput> inputs) {
        if (inputs == null || inputs.isEmpty()) return List.of();

        int n = inputs.size();
        GridSpec[] grids = new GridSpec[n];
        boolean[] nonControls = new boolean[n];
        boolean[] vehicleLikely = new boolean[n];
        boolean[] dailyApps = new boolean[n];
        int[] scores = new int[n];

        Map<String, List<Integer>> byPackage = new HashMap<>();
        for (int i = 0; i < n; i++) {
            CandidateInput in = inputs.get(i);
            grids[i] = resolveGridSpec(
                    in.minWidthPx(), in.minHeightPx(),
                    in.targetCellWidth(), in.targetCellHeight(),
                    in.density(), in.widgetLabel(), in.providerClass(), in.initialLayout());
            dailyApps[i] = isLikelyUnrelatedDailyApp(in.packageName(), in.appLabel());
            vehicleLikely[i] = isLikelyVehicleCandidate(in);
            nonControls[i] = isNonControlAuxiliaryWidget(
                    in.widgetLabel(), in.providerClass(), in.initialLayout());
            scores[i] = candidateSuitabilityScore(in, grids[i], nonControls[i]);
            byPackage.computeIfAbsent(safe(in.packageName()), k -> new ArrayList<>()).add(i);
        }

        List<CandidateAdvice> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            CandidateInput in = inputs.get(i);
            GridSpec grid = grids[i];
            List<Integer> siblings = byPackage.getOrDefault(safe(in.packageName()), List.of(i));
            int siblingCount = siblings.size();

            int bestSiblingIdx = -1;
            int bestSiblingScore = Integer.MIN_VALUE;
            boolean packageHasLargeOverview = false;
            boolean packageHasMedium4x2 = false;
            for (int sibIdx : siblings) {
                GridSpec sibGrid = grids[sibIdx];
                if (!nonControls[sibIdx] && sibGrid.isFullControlSize()) {
                    if (sibGrid.isLargeOverviewSize()) packageHasLargeOverview = true;
                    else packageHasMedium4x2 = true;
                }
                if (scores[sibIdx] > bestSiblingScore) {
                    bestSiblingScore = scores[sibIdx];
                    bestSiblingIdx = sibIdx;
                }
            }

            boolean hasBetterFullSizeSibling = bestSiblingIdx >= 0
                    && bestSiblingIdx != i
                    && grids[bestSiblingIdx].isFullControlSize()
                    && !nonControls[bestSiblingIdx]
                    && (grid.isMiniCard() || nonControls[i]);

            String bestSiblingTitle = "";
            if (hasBetterFullSizeSibling) {
                CandidateInput bestIn = inputs.get(bestSiblingIdx);
                bestSiblingTitle = bestIn.displayTitle() + " (" + grids[bestSiblingIdx].gridBadge() + ")";
            } else {
                bestSiblingIdx = -1;
            }

            Tier tier;
            String badge;
            String reason;

            if (in.knownBrand()) {
                tier = Tier.KNOWN_BRAND;
                String tag = safe(in.knownBadgeTag()).replace("[", "").replace("]", "").trim();
                badge = tag.isEmpty() ? "已支持品牌" : tag;
                reason = "该品牌已有现成适配支持，无需提交未收录申请，可直接前往品牌中心启用或下载。";
            } else if (in.systemApp() || dailyApps[i]) {
                tier = Tier.SYSTEM_OR_DAILY;
                badge = in.systemApp() ? "系统组件" : "日常应用";
                reason = "系统或日常工具组件（非车企控车卡片）。";
            } else if (nonControls[i]) {
                tier = Tier.NON_CONTROL;
                badge = "非控车辅助卡 · " + grid.gridBadge();
                reason = hasBetterFullSizeSibling
                        ? "疑似资讯/电站/活动辅助卡，建议改选同应用车控组件「" + bestSiblingTitle + "」。"
                        : "名称含电站/资讯/社区等非车控特征，通常不含车锁与空调按钮。";
            } else if (grid.isMiniCard()) {
                if (hasBetterFullSizeSibling) {
                    tier = Tier.SUBOPTIMAL_MINI;
                    badge = grid.gridBadge() + " 偏小 · 建议换大卡";
                    reason = "小尺寸卡常仅含快捷图标或单项续航、缺少车锁/空调按钮；推荐改选同应用「"
                            + bestSiblingTitle + "」。";
                } else {
                    tier = Tier.CANDIDATE;
                    badge = grid.gridBadge() + " 紧凑卡";
                    reason = "该应用仅提供此尺寸组件，绑定后请在沙盒确认是否包含车况与控车按钮。";
                }
            } else if (vehicleLikely[i]) {
                tier = Tier.RECOMMENDED;
                if (grid.isLargeOverviewSize()) {
                    badge = "推荐 · " + grid.gridBadge() + " 全功能卡";
                    reason = packageHasMedium4x2
                            ? "同应用含 4×2 与 4×4 组件：4×4 大卡通常同时包含「续航车况 + 车锁/空调按钮」，推荐优先选择。"
                            : "大尺寸车控概览卡，通常同时具备续航电量、状态回读与多项控车按钮。";
                } else {
                    badge = "推荐 · " + grid.gridBadge() + " 车控卡";
                    reason = packageHasLargeOverview
                            ? "标准 4×2 车控尺寸；若绑定后发现仅有按钮无续航（或仅有续航无按钮），可换绑同应用 4×4 大卡。"
                            : "标准多键车控尺寸，通常包含续航车况与车锁/空调按钮。";
                }
            } else {
                tier = Tier.CANDIDATE;
                badge = grid.gridBadge() + " 候选组件";
                reason = "未收录应用大尺寸组件，可点右侧「预览」核对是否为车企控车卡片。";
            }

            out.add(new CandidateAdvice(
                    in.index(),
                    grid,
                    tier,
                    badge,
                    reason,
                    vehicleLikely[i],
                    siblingCount,
                    bestSiblingIdx,
                    bestSiblingTitle));
        }
        return out;
    }

    static Comparator<CandidateAdvice> rankingComparator(List<CandidateInput> inputs) {
        return (a, b) -> {
            int tierDiff = Integer.compare(tierRank(a.tier()), tierRank(b.tier()));
            if (tierDiff != 0) return tierDiff;
            if (a.vehicleLikely() != b.vehicleLikely()) {
                return a.vehicleLikely() ? -1 : 1;
            }
            CandidateInput inA = inputs.get(a.index());
            CandidateInput inB = inputs.get(b.index());
            int appCmp = safe(inA.appLabel()).compareToIgnoreCase(safe(inB.appLabel()));
            if (appCmp != 0) return appCmp;
            int areaA = a.grid().cols() * a.grid().rows();
            int areaB = b.grid().cols() * b.grid().rows();
            if (areaA != areaB) return Integer.compare(areaB, areaA);
            return Integer.compare(b.grid().widthDp(), a.grid().widthDp());
        };
    }

    private static int tierRank(Tier tier) {
        return switch (tier) {
            case RECOMMENDED -> 0;
            case CANDIDATE -> 1;
            case SUBOPTIMAL_MINI -> 2;
            case NON_CONTROL -> 3;
            case KNOWN_BRAND -> 4;
            case SYSTEM_OR_DAILY -> 5;
        };
    }

    static PickerFilter defaultFilterFor(List<CandidateAdvice> advices) {
        if (advices != null) {
            for (CandidateAdvice adv : advices) {
                if (adv.matchesFilter(PickerFilter.RECOMMENDED_FOCUS)) {
                    return PickerFilter.RECOMMENDED_FOCUS;
                }
            }
        }
        return PickerFilter.ALL_UNLISTED;
    }

    /**
     * Audits a captured {@code .pccsnap.json} snapshot against optional sibling candidates from the
     * same package so the user gets immediate, actionable feedback before submitting.
     */
    static SnapshotAudit auditSnapshot(String snapshotJson,
                                       float fallbackDensity,
                                       List<CandidateInput> allInputs,
                                       List<CandidateAdvice> allAdvices) {
        if (snapshotJson == null || snapshotJson.isBlank()) {
            GridSpec unknown = new GridSpec(4, 2, 0, 0);
            return new SnapshotAudit(
                    AuditLevel.NEEDS_ATTENTION,
                    "尚未采集到有效组件快照",
                    "请先在探测沙盒选择车企官方 4×2 或 4×4 车控小组件完成采样。",
                    unknown, 0, 0, 0, 0, 0,
                    false, true, true, false, false, -1, "",
                    List.of());
        }
        try {
            JSONObject root = new JSONObject(snapshotJson.trim());
            JSONObject env = root.optJSONObject("environment");
            int densityDpi = env == null ? 0 : env.optInt("densityDpi", 0);
            float snapDensity = densityDpi > 0 ? (densityDpi / 160f)
                    : (fallbackDensity > 0f ? fallbackDensity : 1f);

            JSONObject target = root.optJSONObject("target");
            String pkg = target == null ? "" : target.optString("packageName", "").trim();
            String provider = target == null ? "" : target.optString("provider", "").trim();
            String initialLayout = target == null ? "" : target.optString("initialLayout", "").trim();
            String appLabel = target == null ? "" : target.optString("appLabel", "").trim();
            int rawMinW = target == null ? 0 : target.optInt("minWidthDp", 0);
            int rawMinH = target == null ? 0 : target.optInt("minHeightDp", 0);
            boolean looksLikeRawPx = (rawMinW > 480 || rawMinH > 480) && snapDensity > 1.5f;
            int minWForResolve = looksLikeRawPx ? rawMinW : Math.round(rawMinW * snapDensity);
            int minHForResolve = looksLikeRawPx ? rawMinH : Math.round(rawMinH * snapDensity);

            GridSpec grid = resolveGridSpec(
                    minWForResolve, minHForResolve, 0, 0, snapDensity,
                    appLabel, provider, initialLayout);

            int betterSiblingIndex = -1;
            String betterSiblingTitle = "";
            if (!pkg.isEmpty() && allInputs != null && allAdvices != null
                    && allInputs.size() == allAdvices.size()) {
                for (int i = 0; i < allInputs.size(); i++) {
                    CandidateInput in = allInputs.get(i);
                    if (pkg.equals(in.packageName()) && provider.equals(in.providerClass())) {
                        CandidateAdvice matched = allAdvices.get(i);
                        if (matched.hasBetterSibling()) {
                            betterSiblingIndex = matched.recommendedSiblingIndex();
                            betterSiblingTitle = matched.recommendedSiblingTitle();
                        }
                        break;
                    }
                }
                if (betterSiblingIndex < 0) {
                    int bestArea = grid.cols() * grid.rows();
                    for (int i = 0; i < allInputs.size(); i++) {
                        CandidateInput in = allInputs.get(i);
                        CandidateAdvice adv = allAdvices.get(i);
                        if (!pkg.equals(in.packageName()) || provider.equals(in.providerClass())) continue;
                        if (adv.tier() == Tier.RECOMMENDED) {
                            int area = adv.grid().cols() * adv.grid().rows();
                            if (grid.isMiniCard() || area > bestArea) {
                                bestArea = area;
                                betterSiblingIndex = in.index();
                                betterSiblingTitle = in.displayTitle() + " (" + adv.grid().gridBadge() + ")";
                            }
                        }
                    }
                }
            }
            boolean hasBetterSibling = betterSiblingIndex >= 0;

            JSONObject iconsObj = root.optJSONObject("icons");
            int iconCount = iconsObj == null ? 0 : iconsObj.length();

            JSONArray frames = root.optJSONArray("frames");
            int frameCount = frames == null ? 0 : frames.length();
            JSONObject latestFrame = (frames != null && frameCount > 0)
                    ? frames.optJSONObject(frameCount - 1)
                    : null;

            String rootLayout = latestFrame == null ? initialLayout
                    : latestFrame.optString("rootLayout", initialLayout);
            long revision = latestFrame == null ? 0L : latestFrame.optLong("revision", 0L);
            JSONArray nodes = latestFrame == null ? null : latestFrame.optJSONArray("nodes");

            int visibleNodes = 0;
            int childClickable = 0;
            int telemetryHints = 0;
            boolean unloggedGate = false;

            if (nodes != null) {
                for (int i = 0; i < nodes.length(); i++) {
                    JSONObject node = nodes.optJSONObject(i);
                    if (node == null) continue;
                    String vis = node.optString("vis", "");
                    if (!"V".equals(vis)) continue;
                    visibleNodes++;
                    String path = node.optString("path", "");
                    boolean click = node.optBoolean("click", false);
                    if (!"0".equals(path) && click) {
                        childClickable++;
                    }
                    String id = node.optString("id", "");
                    String text = node.optString("text", "");
                    String desc = node.optString("desc", "");
                    String cls = node.optString("cls", "");
                    JSONArray hints = node.optJSONArray("hints");
                    boolean nodeHasGate = containsUnloggedToken(id, text, desc);
                    boolean nodeHasTelemetry = false;
                    if (hints != null) {
                        for (int h = 0; h < hints.length(); h++) {
                            String hint = hints.optString(h, "");
                            if ("unavailable_gate".equals(hint)) {
                                nodeHasGate = true;
                            } else if ("vehicle_status".equals(hint)
                                    || "energy_or_range".equals(hint)
                                    || "refresh_timestamp".equals(hint)
                                    || "loading_or_energy_bar".equals(hint)
                                    || "progress_bar".equals(hint)) {
                                nodeHasTelemetry = true;
                            }
                        }
                    }
                    if (nodeHasGate) {
                        unloggedGate = true;
                    } else if (nodeHasTelemetry
                            || "ProgressBar".equals(cls)
                            || text.contains("<NUM:")
                            || text.contains("km")
                            || text.contains("%")) {
                        telemetryHints++;
                    }
                }
            }

            boolean stubLayout = rootLayout.toLowerCase(Locale.ROOT).contains("glance_app_widget_stub")
                    || rootLayout.toLowerCase(Locale.ROOT).contains("loading");
            boolean skeletonOnly = frameCount == 0 || visibleNodes <= 1 || stubLayout
                    || (revision <= 1L && childClickable == 0 && !unloggedGate);
            boolean zeroButtons = childClickable == 0;
            boolean pureButtonsNoTelemetry = childClickable >= 2 && telemetryHints == 0 && !unloggedGate;

            List<CheckItem> checks = new ArrayList<>(4);
            if (grid.isMiniCard()) {
                checks.add(new CheckItem(
                        "组件尺寸 · " + grid.gridBadge(),
                        hasBetterSibling
                                ? "当前为小尺寸卡，建议切换同应用「" + betterSiblingTitle + "」获取完整车况与控车键"
                                : "当前为 " + grid.dimensionSummary() + " 小尺寸卡片，建议确认应用是否提供 4×2 / 4×4 大卡片",
                        CheckStatus.WARN));
            } else {
                checks.add(new CheckItem(
                        "组件尺寸 · " + grid.gridBadge(),
                        "符合 " + grid.dimensionSummary() + " 标准车控组件规格",
                        CheckStatus.PASS));
            }

            if (unloggedGate) {
                checks.add(new CheckItem(
                        "登录与车况 · 检测到未登录/未绑车遮罩",
                        "请先打开车企官方 App 登录并绑定车辆，返回沙盒点击刷新后再提交",
                        CheckStatus.WARN));
            } else if (skeletonOnly) {
                checks.add(new CheckItem(
                        "登录与车况 · 仍处初始骨架帧",
                        "组件尚未渲染出完整内容，请确认官方 App 已登录绑车并在沙盒轻点组件唤醒",
                        CheckStatus.WARN));
            } else if (pureButtonsNoTelemetry) {
                checks.add(new CheckItem(
                        "登录与车况 · 未见续航/电量文本",
                        hasBetterSibling
                                ? "该卡片仅含控车按钮无车况，换绑「" + betterSiblingTitle + "」可同时支持表盘续航显示"
                                : "该卡片为纯按钮型组件（若官方另有 4×4 车辆概览卡，建议优先采集概览+控车一体卡）",
                        CheckStatus.INFO));
            } else {
                checks.add(new CheckItem(
                        "登录与车况 · 已就绪",
                        "已读到真实视图层级（检出 " + Math.max(1, telemetryHints) + " 项车况/时间特征节点）",
                        CheckStatus.PASS));
            }

            if (zeroButtons) {
                String btnDetail;
                if (unloggedGate) {
                    btnDetail = "受未登录/未绑车状态遮挡，登录刷新后才会显示控车按钮";
                } else if (hasBetterSibling) {
                    btnDetail = "当前卡片未检出独立控车按钮，强烈建议换绑「" + betterSiblingTitle + "」";
                } else {
                    btnDetail = "暂未检出子级可点控车按钮（可能为纯车况展示卡或需点击跳 App）";
                }
                checks.add(new CheckItem("控车按钮 · 0 个子级按钮", btnDetail, CheckStatus.WARN));
            } else {
                checks.add(new CheckItem(
                        "控车按钮 · " + childClickable + " 个可点控件",
                        "已采集 " + childClickable + " 个子级按钮与 " + iconCount + " 枚脱敏按钮图标",
                        CheckStatus.PASS));
            }

            if (frameCount >= 2) {
                checks.add(new CheckItem(
                        "多帧对比 · 已采 " + frameCount + " 帧",
                        "已包含点击前后的状态差分记录，有助于精准识别开关方向",
                        CheckStatus.PASS));
            } else {
                checks.add(new CheckItem(
                        "多帧对比 · 已采 1 帧基准",
                        "可选：在沙盒轻点一次刷新或车锁按钮，可自动补充第 2 帧状态对比",
                        CheckStatus.INFO));
            }

            AuditLevel level;
            String headline;
            String suggestion;
            if (unloggedGate) {
                level = AuditLevel.NEEDS_ATTENTION;
                headline = "检测到组件处于「未登录 / 未绑车」遮罩态";
                suggestion = "当前快照仅包含登录提示层，无法提取车况与按钮 ID。请先打开官方 App 登录并绑车，再回沙盒刷新抓帧。";
            } else if (skeletonOnly) {
                level = AuditLevel.NEEDS_ATTENTION;
                headline = "当前组件仍停在初始加载骨架帧";
                suggestion = "组件尚未完成真实布局渲染，建议在沙盒内等待或轻点组件刷新出车况后再提交。";
            } else if (zeroButtons && hasBetterSibling) {
                level = AuditLevel.NEEDS_ATTENTION;
                headline = "当前组件缺少控车按钮，同应用有更优大卡片";
                suggestion = "建议一键切换为「" + betterSiblingTitle + "」，避免采到无按钮的小卡或纯展示卡。";
            } else if (grid.isMiniCard() && hasBetterSibling) {
                level = AuditLevel.CAUTION;
                headline = "当前所选为 " + grid.gridBadge() + " 小卡，同应用提供更大车控卡";
                suggestion = "建议切换为「" + betterSiblingTitle + "」以获得更完整的续航车况与车控按钮。";
            } else if (zeroButtons) {
                level = AuditLevel.CAUTION;
                headline = "当前组件未检出独立控车按钮（纯车况或整卡跳转）";
                suggestion = "若官方桌面小组件列表中还有更大尺寸（4×2 / 4×4）控车卡片，建议点击「更换小组件」重新选择。";
            } else if (pureButtonsNoTelemetry && hasBetterSibling) {
                level = AuditLevel.CAUTION;
                headline = "已检出控车按钮，但同应用另有 4×4 概览大卡";
                suggestion = "当前卡片无续航文本；若「" + betterSiblingTitle + "」同时含续航与控车键，换绑后适配效果更佳。";
            } else {
                level = AuditLevel.READY;
                headline = "组件选型与车况按钮结构核验通过";
                suggestion = "已包含 " + grid.gridBadge() + " 真实布局、" + childClickable
                        + " 个可点控件与 " + iconCount + " 枚图标，可直接提交适配。";
            }

            return new SnapshotAudit(
                    level,
                    headline,
                    suggestion,
                    grid,
                    frameCount,
                    visibleNodes,
                    childClickable,
                    telemetryHints,
                    iconCount,
                    unloggedGate,
                    skeletonOnly,
                    zeroButtons,
                    pureButtonsNoTelemetry,
                    hasBetterSibling,
                    betterSiblingIndex,
                    betterSiblingTitle,
                    List.copyOf(checks));
        } catch (JSONException badJson) {
            GridSpec unknown = new GridSpec(4, 2, 0, 0);
            return new SnapshotAudit(
                    AuditLevel.NEEDS_ATTENTION,
                    "快照格式解析失败",
                    "请重新在探测沙盒采集一次组件快照。",
                    unknown, 0, 0, 0, 0, 0,
                    false, true, true, false, false, -1, "",
                    List.of());
        }
    }

    private static boolean containsUnloggedToken(String id, String text, String desc) {
        String hay = (safe(id) + " " + safe(text) + " " + safe(desc)).toLowerCase(Locale.ROOT);
        for (String token : UNLOGGED_OR_UNBOUND_TOKENS) {
            if (hay.contains(token)) return true;
        }
        return false;
    }

    /**
     * Compiles desensitized frames from a {@code .pccsnap.json} payload into normalized wireframe
     * boxes and Base64 48x48 icons so owners can visually preview the captured widget structure.
     */
    static List<WireframeFrame> compileWireframeFrames(String snapshotJson) {
        if (snapshotJson == null || snapshotJson.isBlank()) return List.of();
        try {
            JSONObject root = new JSONObject(snapshotJson.trim());
            JSONObject iconsDict = root.optJSONObject("icons");
            JSONArray frames = root.optJSONArray("frames");
            if (frames == null || frames.length() == 0) return List.of();

            List<WireframeFrame> compiledFrames = new ArrayList<>(frames.length());
            for (int f = 0; f < frames.length(); f++) {
                JSONObject frame = frames.optJSONObject(f);
                if (frame == null) continue;
                String label = frame.optString("label", "frame_" + (char) ('a' + f));
                String rootLayout = frame.optString("rootLayout", "");
                JSONArray rootSize = frame.optJSONArray("rootSizePx");
                int rootW = (rootSize != null && rootSize.length() >= 2) ? rootSize.optInt(0, 900) : 900;
                int rootH = (rootSize != null && rootSize.length() >= 2) ? rootSize.optInt(1, 480) : 480;

                JSONArray nodes = frame.optJSONArray("nodes");
                List<WireframeNode> drawNodes = new ArrayList<>();
                int visibleCount = 0;
                int childClickCount = 0;
                int frameIcons = 0;
                boolean frameGate = false;

                List<String> unpositionedLabels = new ArrayList<>();

                if (nodes != null) {
                    for (int i = 0; i < nodes.length(); i++) {
                        JSONObject node = nodes.optJSONObject(i);
                        if (node == null || !"V".equals(node.optString("vis", ""))) continue;
                        visibleCount++;
                        String path = node.optString("path", "");
                        boolean isRoot = "0".equals(path);
                        boolean click = node.optBoolean("click", false);
                        if (!isRoot && click) childClickCount++;

                        String cls = node.optString("cls", "View");
                        String id = node.optString("id", "");
                        String text = node.optString("text", "").trim();
                        String desc = node.optString("desc", "").trim();
                        String iconRef = node.optString("iconRef", "").trim();
                        String skipped = node.optString("imageSkipped", "").trim();
                        String iconB64 = "";
                        if (!iconRef.isEmpty() && iconsDict != null) {
                            JSONObject iconEntry = iconsDict.optJSONObject(iconRef);
                            if (iconEntry != null) {
                                iconB64 = iconEntry.optString("png48", "");
                                frameIcons++;
                            }
                        }

                        boolean isGate = containsUnloggedToken(id, text, desc);
                        boolean isRefresh = false;
                        JSONArray hints = node.optJSONArray("hints");
                        if (hints != null) {
                            for (int h = 0; h < hints.length(); h++) {
                                String hint = hints.optString(h, "");
                                if ("unavailable_gate".equals(hint)) isGate = true;
                                if ("refresh_trigger".equals(hint) || "refresh_timestamp".equals(hint)) {
                                    isRefresh = true;
                                }
                            }
                        }
                        if (isGate) frameGate = true;

                        boolean isHero = SnapshotRedactor.SKIP_LARGE_HERO_IMAGE.equals(skipped)
                                || id.toLowerCase(Locale.ROOT).contains("vehicle_pic")
                                || id.toLowerCase(Locale.ROOT).contains("car_img")
                                || id.toLowerCase(Locale.ROOT).contains("carimage");

                        Integer progressPct = null;
                        JSONObject prog = node.optJSONObject("progress");
                        if (prog != null && !prog.optBoolean("indeterminate", false)) {
                            int min = prog.optInt("min", 0);
                            int max = prog.optInt("max", 100);
                            int val = prog.optInt("val", 0);
                            if (max > min) {
                                progressPct = clamp(Math.round(100f * (val - min) / (max - min)), 0, 100);
                            }
                        }

                        if (isRoot) continue;

                        String displayText = !text.isEmpty() ? text : desc;
                        boolean meaningfulLeaf = (!click && (!displayText.isEmpty()
                                || !iconB64.isEmpty() || isHero || progressPct != null || isGate))
                                || click;
                        if (!meaningfulLeaf) continue;

                        JSONArray bounds = node.optJSONArray("bounds");
                        if (bounds != null && bounds.length() == 4) {
                            int rawX = bounds.optInt(0, 0);
                            int rawY = bounds.optInt(1, 0);
                            int rawW = bounds.optInt(2, 0);
                            int rawH = bounds.optInt(3, 0);
                            if (rawW > 0 && rawH > 0) {
                                int x = clamp(rawX, 0, 960);
                                int y = clamp(rawY, 0, 960);
                                int w = clamp(rawW, 32, 1000 - x);
                                int h = clamp(rawH, 36, 1000 - y);
                                drawNodes.add(new WireframeNode(
                                        id, cls, x, y, w, h,
                                        click, isGate, isHero, isRefresh,
                                        displayText, iconB64, progressPct));
                                continue;
                            }
                        }
                        String fallbackToken = !displayText.isEmpty() ? displayText
                                : (!id.isEmpty() ? id : cls);
                        if (!fallbackToken.isEmpty() && unpositionedLabels.size() < 8) {
                            unpositionedLabels.add((click ? "[可点] " : "") + fallbackToken);
                        }
                    }
                }

                if (drawNodes.isEmpty() && !unpositionedLabels.isEmpty()) {
                    int cols = Math.min(4, Math.max(2, unpositionedLabels.size()));
                    int cellW = 920 / cols;
                    for (int idx = 0; idx < unpositionedLabels.size(); idx++) {
                        int col = idx % cols;
                        int row = idx / cols;
                        String token = unpositionedLabels.get(idx);
                        boolean click = token.startsWith("[可点] ");
                        drawNodes.add(new WireframeNode(
                                "", "View",
                                40 + col * cellW,
                                120 + row * 380,
                                cellW - 24,
                                300,
                                click,
                                frameGate,
                                false,
                                false,
                                click ? token.substring(5) : token,
                                "",
                                null));
                    }
                }

                compiledFrames.add(new WireframeFrame(
                        label, rootLayout, rootW, rootH,
                        visibleCount, childClickCount, frameIcons, frameGate,
                        List.copyOf(drawNodes)));
            }
            return List.copyOf(compiledFrames);
        } catch (JSONException invalid) {
            return List.of();
        }
    }

    private static final String AUTO_WIDGET_SPEC_PREFIX = "所选组件规格：";

    static String formatAdaptSummaryNote(String providerClass, SnapshotAudit audit) {
        if (audit == null) return "";
        String shortProv = safe(providerClass);
        int dot = shortProv.lastIndexOf('.');
        if (dot >= 0 && dot + 1 < shortProv.length()) {
            shortProv = shortProv.substring(dot + 1);
        }
        String statusTag = switch (audit.level()) {
            case READY -> "体检通过";
            case CAUTION -> (audit.pureButtonsWithoutTelemetry() ? "纯按钮无续航" : "建议核对大卡");
            case NEEDS_ATTENTION -> (audit.unloggedOrUnavailableGate() ? "未登录遮罩态"
                    : (audit.skeletonOnly() ? "初始骨架帧" : "0控车键"));
        };
        StringBuilder sb = new StringBuilder(AUTO_WIDGET_SPEC_PREFIX);
        if (!shortProv.isEmpty()) {
            sb.append(shortProv).append(" · ");
        }
        sb.append(audit.grid().dimensionSummary())
                .append(" · ").append(audit.childClickableCount()).append("键/")
                .append(audit.iconCount()).append("图标/")
                .append(Math.max(1, audit.frameCount())).append("帧 (")
                .append(statusTag).append(')');
        return sb.toString();
    }

    static String mergeAdaptSummaryWithSpec(String basePrefill, String providerClass, SnapshotAudit audit) {
        String specLine = formatAdaptSummaryNote(providerClass, audit);
        if (basePrefill == null || basePrefill.isBlank()) return specLine;
        String[] lines = basePrefill.replace("\r\n", "\n").split("\n");
        List<String> kept = new ArrayList<>(lines.length + 1);
        for (String line : lines) {
            if (!line.trim().startsWith(AUTO_WIDGET_SPEC_PREFIX)) {
                kept.add(line);
            }
        }
        if (specLine.isEmpty()) return String.join("\n", kept).trim();
        if (kept.isEmpty()) return specLine;
        List<String> merged = new ArrayList<>(kept.size() + 1);
        merged.add(kept.get(0));
        merged.add(specLine);
        for (int i = 1; i < kept.size(); i++) {
            if (!kept.get(i).isBlank()) merged.add(kept.get(i));
        }
        return String.join("\n", merged);
    }

    private static String safe(String raw) {
        return raw == null ? "" : raw.trim();
    }
}
