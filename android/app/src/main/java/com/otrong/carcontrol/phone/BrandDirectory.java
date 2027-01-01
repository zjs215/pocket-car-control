package com.otrong.carcontrol.phone;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure JVM-testable automaker (OEM) taxonomy, multi-keyword search matcher, and grouping pipeline
 * for built-in, online catalog, and locally imported vehicle brand packs.
 *
 * <p>Keeps {@code catalog.json} wire schema 100% backward-compatible with older released phone APKs
 * by maintaining client-side automaker metadata with package/name heuristics for future packs.
 */
final class BrandDirectory {
    static final String ALL_GROUPS = "all";

    enum SourceFilter {
        ALL("all"),
        BUILT_IN("built_in"),
        ONLINE("online"),
        INSTALLED("installed");

        final String key;

        SourceFilter(String key) {
            this.key = key;
        }

        static SourceFilter fromKey(String key) {
            if (key != null) {
                for (SourceFilter item : values()) {
                    if (item.key.equals(key)) return item;
                }
            }
            return ALL;
        }
    }

    enum ItemKind {
        BUILT_IN,
        ONLINE,
        LOCAL_ONLY
    }

    record AutomakerGroup(String id, String title, String chipLabel, String subtitle, int order) {}

    record BrandMeta(AutomakerGroup group, String note, String searchKeywords, int orderInGroup) {}

    record Item(
            ItemKind kind,
            String slug,
            String displayName,
            String androidPackage,
            List<String> features,
            BrandConfig builtIn,
            BrandCatalog.Entry onlineEntry,
            BrandConfig installedExternal,
            AutomakerGroup group,
            String brandNote,
            int orderInGroup,
            int sourceIndex) {
        boolean isBuiltIn() {
            return kind == ItemKind.BUILT_IN;
        }
    }

    record GroupChip(AutomakerGroup group, int count) {}

    record GroupedSection(AutomakerGroup group, List<Item> builtInItems, List<Item> externalItems) {
        int totalCount() {
            return builtInItems.size() + externalItems.size();
        }
    }

    record DirectoryView(
            List<GroupChip> groupChips,
            String effectiveGroupId,
            List<GroupedSection> sections,
            int matchedCount,
            int sourceTotalCount,
            String normalizedQuery) {
        boolean hasSearchQuery() {
            return !normalizedQuery.isEmpty();
        }
    }

    static final AutomakerGroup GROUP_GEELY = new AutomakerGroup(
            "geely", "吉利控股集团", "吉利控股", "吉利银河 · 领克 · 吉利汽车 · 极氪 · 沃尔沃 · 极越", 10);
    static final AutomakerGroup GROUP_SAIC = new AutomakerGroup(
            "saic", "上汽集团", "上汽集团", "MG 名爵 · 荣威 · 飞凡 · 智己 · 上汽大众 · 别克 · 五菱 · 宝骏", 20);
    static final AutomakerGroup GROUP_CHERY = new AutomakerGroup(
            "chery", "奇瑞控股集团", "奇瑞控股", "奇瑞 · 捷途 · 星途 · iCAR · 奇瑞QQ", 30);
    static final AutomakerGroup GROUP_CHANGAN = new AutomakerGroup(
            "changan", "长安汽车集团", "长安汽车", "长安引力 · 深蓝 · 长安启源 · 阿维塔", 40);
    static final AutomakerGroup GROUP_DONGFENG = new AutomakerGroup(
            "dongfeng", "东风汽车集团", "东风汽车", "岚图 · 东风奕派 · 东风风行 · 东风日产 · 启辰", 50);
    static final AutomakerGroup GROUP_FAW = new AutomakerGroup(
            "faw", "中国一汽集团", "中国一汽", "红旗 · 一汽奔腾 · 一汽-大众", 60);
    static final AutomakerGroup GROUP_GAC = new AutomakerGroup(
            "gac", "广汽集团", "广汽集团", "广汽埃安 · 广汽昊铂 · 广汽传祺 · 广汽丰田（丰云行）", 70);
    static final AutomakerGroup GROUP_NIO = new AutomakerGroup(
            "nio", "蔚来集团", "蔚来集团", "蔚来 · 乐道 · 萤火虫", 80);
    static final AutomakerGroup GROUP_BAIC = new AutomakerGroup(
            "baic", "北汽集团", "北汽集团", "极狐 · 北京越野", 90);
    static final AutomakerGroup GROUP_BYD = new AutomakerGroup(
            "byd", "比亚迪集团", "比亚迪", "王朝 · 海洋 · 腾势 · 方程豹 · 仰望", 100);
    static final AutomakerGroup GROUP_GWM = new AutomakerGroup(
            "gwm", "长城汽车", "长城汽车", "哈弗 · 坦克 · 魏牌 · 欧拉 · 长城炮", 110);
    static final AutomakerGroup GROUP_LIXIANG = new AutomakerGroup(
            "lixiang", "理想汽车", "理想汽车", "理想 L 系列 · MEGA · i 系列", 120);
    static final AutomakerGroup GROUP_XIAOMI = new AutomakerGroup(
            "xiaomi", "小米汽车", "小米汽车", "小米 SU7 · YU7", 130);
    static final AutomakerGroup GROUP_XPENG = new AutomakerGroup(
            "xpeng", "小鹏汽车", "小鹏汽车", "小鹏 MONA · P7+ · G6 · G9 · X9", 140);
    static final AutomakerGroup GROUP_LEAPMOTOR = new AutomakerGroup(
            "leapmotor", "零跑汽车", "零跑汽车", "零跑 C 系列 · B 系列 · T03", 150);
    static final AutomakerGroup GROUP_SERES = new AutomakerGroup(
            "seres", "赛力斯集团", "赛力斯", "赛力斯蓝电 · AITO 问界", 160);
    static final AutomakerGroup GROUP_HOZON = new AutomakerGroup(
            "hozon", "合众汽车", "哪吒/合众", "哪吒汽车 NETA", 170);
    static final AutomakerGroup GROUP_MERCEDES = new AutomakerGroup(
            "mercedes", "梅赛德斯-奔驰", "奔驰", "北京奔驰 · 进口奔驰", 180);
    static final AutomakerGroup GROUP_HARMONY = new AutomakerGroup(
            "harmony", "鸿蒙智行 / 华为乾崑", "华为乾崑", "乾崑车控 · 问界 · 智界 · 享界 · 尊界", 190);
    static final AutomakerGroup GROUP_HONDA = new AutomakerGroup(
            "honda", "本田中国", "本田", "广汽本田 · 东风本田（智导互联）", 200);
    static final AutomakerGroup GROUP_BMW = new AutomakerGroup(
            "bmw", "宝马集团", "宝马", "华晨宝马 · 进口宝马 · MINI", 210);
    static final AutomakerGroup GROUP_TESLA = new AutomakerGroup(
            "tesla", "特斯拉", "特斯拉", "Tesla Model 3 / Y / S / X", 220);
    static final AutomakerGroup GROUP_HYUNDAI_KIA = new AutomakerGroup(
            "hyundai-kia", "现代起亚集团", "现代/起亚", "北京现代（Bluelink）· 悦达起亚（Kia Connect）· 捷尼赛思", 222);
    static final AutomakerGroup GROUP_MAZDA = new AutomakerGroup(
            "mazda", "马自达中国", "马自达", "长安马自达（悦马星空）· EZ-6 · EZ-60", 225);
    static final AutomakerGroup GROUP_VW_ANHUI = new AutomakerGroup(
            "vw-anhui", "大众汽车集团", "大众安徽", "大众安徽（ID. 与众）", 228);
    static final AutomakerGroup GROUP_FORD = new AutomakerGroup(
            "ford", "福特汽车集团", "福特/林肯", "福特派互联（长安福特 · 江铃福特）· 林肯之道", 229);
    static final AutomakerGroup GROUP_TWO_WHEEL = new AutomakerGroup(
            "two-wheel", "两轮电动车与摩托车企", "两轮车企", "九号出行 · 雅迪智行 · 台铃智能 · 小牛电动 · 金箭智行 · 奔达摩托 · 新大洲本田 · 赛科龙", 230);
    static final AutomakerGroup GROUP_OTHER = new AutomakerGroup(
            "other", "其他车企", "其他车企", "其他已验签车控品牌", 999);

    private static final Map<String, BrandMeta> KNOWN_BRANDS = createKnownBrands();

    private BrandDirectory() {}

    private static Map<String, BrandMeta> createKnownBrands() {
        Map<String, BrandMeta> map = new LinkedHashMap<>();

        // 1. 吉利控股集团 (4 built-in + 2 online + pre-mapped sister marques)
        register(map, "galaxy", GROUP_GEELY, "",
                "吉利银河 银河 galaxy geelygalaxy jiliyinhe jlyh 星舰 星耀 e5 e8 l6 l7", 1);
        register(map, "lynkco", GROUP_GEELY, "",
                "领克 中国版领克 lynk lynkco lingke lk z10 z20 01 03 06 07 08 09 900", 2);
        register(map, "geely", GROUP_GEELY, "",
                "吉利汽车 吉利 geely jili jl 星愿 星瑞 星越 博越 帝豪 熊猫 缤越", 3);
        register(map, "zeekr", GROUP_GEELY, "",
                "极氪 zeekr jike jk 001 007 009 7x mix x", 4);
        register(map, "volvo", GROUP_GEELY, "吉利控股旗下豪华品牌",
                "沃尔沃 volvo woerwo wew xc60 xc90 xc40 s60 s90 em90 ex30", 5);
        register(map, "jiyue", GROUP_GEELY, "吉利与百度联合打造",
                "极越 极越汽车 集度 jiyue jidu jy 01 07", 6);
        register(map, "smart", GROUP_GEELY, "吉利与奔驰合资",
                "smart 精灵 jingling #1 #3 #5", 7);
        register(map, "polestar", GROUP_GEELY, "吉利控股旗下极星",
                "极星 polestar jixing", 8);
        register(map, "lotus", GROUP_GEELY, "吉利控股旗下莲花跑车",
                "路特斯 莲花 lotus lutesi eletre emeya", 9);
        register(map, "radar", GROUP_GEELY, "吉利雷达新能源汽车",
                "雷达 吉利雷达 radar riddara 地平线", 10);

        // 2. 上汽集团
        register(map, "mg", GROUP_SAIC, "上汽名爵 MG Live",
                "名爵 上汽名爵 mg mglive mingjue mj mg4 mg5 mg7 cyberster", 1);
        register(map, "roewe", GROUP_SAIC, "上汽荣威官方 App",
                "荣威 上汽荣威 roewe rongwei rw d7 d5x rx5 i5", 2);
        register(map, "feifan", GROUP_SAIC, "上汽飞凡 Rising Auto",
                "飞凡 飞凡汽车 上汽飞凡 feifan rising risingauto rcar f7 r7 er6 marvelr", 3);
        register(map, "zhiji", GROUP_SAIC, "上汽智己 IM Motors",
                "智己 智己汽车 上汽智己 im immotors zhiji zj l6 ls6 l7 ls7", 4);
        register(map, "svw", GROUP_SAIC, "含大众 ID. / 燃油车系",
                "上汽大众 大众 斯柯达 svw vw volkswagen skoda shangqidazhong sqdz id3 id4x id6x 帕萨特 途观 朗逸", 5);
        register(map, "buick", GROUP_SAIC, "上汽通用 iBuick",
                "别克 上汽通用 通用 ibuick buick bieke bk gl8 昂科威 君越 微蓝 e5", 6);
        register(map, "wuling", GROUP_SAIC, "上汽通用五菱",
                "五菱 五菱汽车 上汽通用五菱 菱菱邦 wuling sgmw wulingqiche wl 缤果 宏光 星光 凯捷 佳辰 星辰 星驰", 7);
        register(map, "baojun", GROUP_SAIC, "上汽通用五菱宝骏汽车+",
                "宝骏 宝骏汽车 宝骏汽车+ 上汽通用五菱 baojun baojunplus sgmw 云朵 云海 悦也 享境 kiwi 华境", 8);
        register(map, "onstar", GROUP_SAIC, "上汽通用安吉星（凯迪拉克 / 别克 / 雪佛兰）",
                "安吉星 上汽通用 凯迪拉克 雪佛兰 别克 onstar cadillac chevrolet buick anjixing", 9);
        register(map, "cadillac", GROUP_SAIC, "上汽通用凯迪拉克",
                "凯迪拉克 上汽通用 cadillac mycadillac kaidilake iq傲歌 锐歌 ct5 xt5", 10);
        register(map, "chevrolet", GROUP_SAIC, "上汽通用雪佛兰",
                "雪佛兰 上汽通用 chevrolet mychevy xuefolan", 11);
        register(map, "maxus", GROUP_SAIC, "上汽大通 MAXUS",
                "上汽大通 大通 maxus shangqidatong", 12);

        // 3. 奇瑞控股集团
        register(map, "chery", GROUP_CHERY, "含风云 / 瑞虎 / 艾瑞泽",
                "奇瑞 奇瑞汽车 风云 瑞虎 艾瑞泽 探索 chery qirui qr", 1);
        register(map, "jetour", GROUP_CHERY, "含旅行者 / 山海系列",
                "捷途 捷途汽车 旅行者 山海 自由者 大圣 jetour jietu jt", 2);
        register(map, "exeed", GROUP_CHERY, "含星纪元 ES / ET",
                "星途 星途汽车 星纪元 瑶光 揽月 凌云 追风 exeed sterra xingtu xt es et", 3);
        register(map, "icar", GROUP_CHERY, "奇瑞新能源 iCAR",
                "icar 奇瑞icar 奇瑞新能源 v23 03 03t", 4);
        register(map, "cheryqq", GROUP_CHERY, "QQ冰淇淋 / 小蚂蚁",
                "奇瑞qq qq冰淇淋 小蚂蚁 无界pro cheryqq qq", 5);
        register(map, "freelander", GROUP_CHERY, "奇瑞捷豹路虎合资新能源 · 神行者8",
                "freelander 神行者 freelander神行者 神行者8 奇瑞捷豹路虎 shenxingzhe sxz fr", 6);

        // 4. 长安汽车集团
        register(map, "changan", GROUP_CHANGAN, "长安汽车 / UNI 引力系列",
                "长安 长安汽车 长安引力 引力域 uni 逸动 cs75 cs55 changan yinliyu ca", 1);
        register(map, "deepal", GROUP_CHANGAN, "长安深蓝汽车",
                "深蓝 深蓝汽车 长安深蓝 deepal shenlan sl s05 s07 l07 sl03 g318 s7", 2);
        register(map, "qiyuan", GROUP_CHANGAN, "长安启源 / 欧尚",
                "启源 长安启源 欧尚 qiyuan oushang qy a07 a05 q05 e07", 3);
        register(map, "avatr", GROUP_CHANGAN, "长安 · 华为 · 宁德时代联合打造",
                "阿维塔 长安阿维塔 avatr avatar aweita awt 06 07 11 12", 4);

        // 5. 东风汽车集团
        register(map, "voyah", GROUP_DONGFENG, "东风岚图汽车",
                "岚图 岚图汽车 东风岚图 voyah lantu lt 梦想家 free 知音 追光", 1);
        register(map, "yipai", GROUP_DONGFENG, "东风奕派 eπ",
                "奕派 东风奕派 eπ epi yipai dfyp 007 008", 2);
        register(map, "forthing", GROUP_DONGFENG, "含风行星海 / 游艇 / 菱智",
                "风行 东风风行 风行星海 菱智 游艇 forthing fengxing dffx v9 s7", 3);
        register(map, "nissan", GROUP_DONGFENG, "东风日产官方 App",
                "日产 东风日产 尼桑 nissan dongfengnissan richan nisang dfrc 轩逸 天籁 奇骏 逍客 n7", 4);
        register(map, "venucia", GROUP_DONGFENG, "东风启辰官方 App",
                "启辰 东风启辰 启辰智联 venucia dongfengvenucia qichen szlanyou 大v ddi dd-i vx6 启辰星 d60 t60", 5);
        register(map, "fengshen", GROUP_DONGFENG, "东风风神官方 App",
                "东风风神 风神 aeolus fengshen dffs dfcyc 皓瀚 皓极 奕炫 ax7 sky ev01 l7", 6);
        register(map, "nammi", GROUP_DONGFENG, "东风纳米",
                "东风纳米 纳米 nammi nami 01", 7);
        register(map, "mengshi", GROUP_DONGFENG, "东风猛士科技",
                "猛士 东风猛士 mengshi mhero 917", 8);

        // 6. 中国一汽集团
        register(map, "hongqi", GROUP_FAW, "一汽红旗智联",
                "红旗 一汽红旗 红旗智联 天工 hongqi hq h5 h6 h9 hs5 eh7 ehs7", 1);
        register(map, "bestune", GROUP_FAW, "一汽奔腾 YOMI",
                "奔腾 一汽奔腾 奔腾yomi yomi 小马 bestune benteng bt b70 t90", 2);
        register(map, "fawvw", GROUP_FAW, "一汽-大众超级 App（含 ID. 系列）",
                "一汽大众 一汽-大众 大众 捷达 fawvw vw volkswagen yiqidazhong yqdz id4crozz id6crozz id7 迈腾 速腾 探岳 高尔夫", 3);
        register(map, "jetta", GROUP_FAW, "一汽-大众捷达",
                "捷达 一汽捷达 jetta jieda", 4);
        register(map, "fawtoyota", GROUP_FAW, "一汽丰田",
                "一汽丰田 丰田 fawtoyota yiqifengtian", 5);

        // 7. 广汽集团
        register(map, "aion", GROUP_GAC, "广汽埃安（含昊铂）",
                "埃安 广汽埃安 昊铂 aion hyper hyptec aian gqaa y s v rt霸王龙 ut", 1);
        register(map, "trumpchi", GROUP_GAC, "广汽传祺官方 App",
                "传祺 广汽传祺 trumpchi gactrumpchi chuanqi gqcq m8 m6 e8 e9 gs8 影豹", 2);
        register(map, "fengyunxing", GROUP_GAC, "广汽丰田官方 App",
                "丰云行 广汽丰田 丰田 toyota gactoyota fengyunxing fyx guangqifengtian ft 凯美瑞 汉兰达 赛那 锋兰达 威兰达 铂智 bz4x 3x", 3);
        register(map, "hyptec", GROUP_GAC, "广汽昊铂",
                "昊铂 广汽昊铂 hyptec hyper haobo gt ht hl", 4);

        // 8. 蔚来集团
        register(map, "nio", GROUP_NIO, "蔚来汽车 NIO",
                "蔚来 蔚来汽车 nio weilai wl et5 et5t et7 et9 es6 es8 ec6 ec7", 1);
        register(map, "onvo", GROUP_NIO, "蔚来旗下乐道 ONVO",
                "乐道 乐道汽车 蔚来乐道 onvo alps ledao ld l60 l90", 2);
        register(map, "firefly", GROUP_NIO, "蔚来旗下 firefly 萤火虫",
                "萤火虫 firefly 蔚来萤火虫 yinghuochong yhc", 3);

        // 9. 北汽集团
        register(map, "arcfox", GROUP_BAIC, "北汽极狐 ARCFOX",
                "极狐 北汽极狐 极狐汽车 arcfox jihu jh 阿尔法 t5 s5 考拉", 1);
        register(map, "baic", GROUP_BAIC, "北京汽车 / 北京越野",
                "北京越野 北京汽车 北汽 baic beijing bjyy beijingyueye bj30 bj40 bj60 bj80", 2);

        // 10. 比亚迪集团
        register(map, "byd", GROUP_BYD, "比亚迪王朝 / 海洋",
                "比亚迪 比亚迪汽车 王朝 海洋 byd biyadi 秦 汉 唐 宋 元 海鸥 海豚 海豹 海狮 夏", 1);
        register(map, "denza", GROUP_BYD, "比亚迪腾势汽车",
                "腾势 比亚迪腾势 denza tengshi d9 n7 z9", 2);
        register(map, "fangchengbao", GROUP_BYD, "比亚迪方程豹汽车",
                "方程豹 比亚迪方程豹 fangchengbao fcb 豹5 豹8 钛3", 3);
        register(map, "yangwang", GROUP_BYD, "比亚迪仰望汽车",
                "仰望 比亚迪仰望 yangwang yw u8 u9 u7", 4);

        // 11. 长城汽车
        register(map, "gwm", GROUP_GWM, "哈弗 / 坦克 / 魏牌 / 欧拉 / 长城炮",
                "长城 长城汽车 哈弗 坦克 魏牌 欧拉 长城炮 gwm greatwall haval tank wey ora poer changcheng cc h6 大狗 猛龙 300 400 500 700 蓝山 高山 好猫", 1);

        // 12. 理想汽车
        register(map, "lixiang", GROUP_LIXIANG, "理想 L 系列 / MEGA / i 系列",
                "理想 理想汽车 车和家 lixiang liauto lx l6 l7 l8 l9 mega", 1);

        // 13. 小米汽车
        register(map, "xiaomi", GROUP_XIAOMI, "小米 SU7 / YU7",
                "小米 小米汽车 xiaomi micar xm su7 yu7 ultra", 1);

        // 14. 小鹏汽车
        register(map, "xpeng", GROUP_XPENG, "小鹏 MONA / P7+ / G6 / G9 / X9",
                "小鹏 小鹏汽车 xpeng xiaopeng xp mona m03 p7 g6 g9 x9", 1);

        // 15. 零跑汽车
        register(map, "leapmotor", GROUP_LEAPMOTOR, "零跑 C 系列 / B 系列 / T03",
                "零跑 零跑汽车 leapmotor lingpao lp c10 c11 c16 c01 b10 t03", 1);

        // 16. 赛力斯集团
        register(map, "landian", GROUP_SERES, "赛力斯集团蓝电汽车",
                "赛力斯 蓝电 赛力斯蓝电 东风小康 风光 seres landian sailisi ld e5", 1);
        register(map, "aito", GROUP_SERES, "赛力斯 AITO 问界",
                "问界 赛力斯 aito wenjie m5 m7 m8 m9", 2);

        // 17. 合众汽车
        register(map, "neta", GROUP_HOZON, "合众新能源哪吒汽车",
                "哪吒 哪吒汽车 合众 合众新能源 neta nezha hozon nz l s x aya gt", 1);

        // 18. 梅赛德斯-奔驰
        register(map, "mercedes", GROUP_MERCEDES, "北京奔驰 / 进口奔驰",
                "奔驰 梅赛德斯 梅赛德斯-奔驰 北京奔驰 mercedes benz daimler benchi bc c级 e级 glc eqe", 1);

        // 19-23. 在途 PR 及常见后续车企预置
        register(map, "qiankun", GROUP_HARMONY, "深圳引望（华为智能汽车解决方案）",
                "华为乾崑 乾崑 鸿蒙智行 华为 引望 问界 智界 享界 尊界 阿维塔 深蓝 岚图 猛士 qiankun huawei yinwang harmony hmz", 1);
        register(map, "harmony", GROUP_HARMONY, "鸿蒙智行生态",
                "鸿蒙智行 问界 智界 享界 尊界 harmony hima aito luxeed stelato maextro", 2);
        register(map, "hondaconnect", GROUP_HONDA, "广汽本田 / 东风本田官方合资",
                "智导互联 本田 广汽本田 东风本田 honda hondaconnect bentian bt 雅阁 思域 皓影 crv 型格 奥德赛", 1);
        register(map, "honda", GROUP_HONDA, "本田中国",
                "本田 广汽本田 东风本田 honda bentian", 2);
        register(map, "bmw", GROUP_BMW, "My BMW 官方 App",
                "宝马 华晨宝马 迷你 bmw mini mybmw baoma bm 3系 5系 x3 x5 i3 ix3", 1);
        register(map, "tesla", GROUP_TESLA, "Tesla 官方 App",
                "特斯拉 tesla tesila tsl model3 modely models modelx", 1);
        register(map, "bluelink", GROUP_HYUNDAI_KIA, "北京现代 / 现代进口官方车联",
                "现代 北京现代 现代汽车 bluelink hyundai ubivelox xiandai xd 伊兰特 索纳塔 途胜 胜达 库斯途 帕里斯帝 沐飒 ioniq5n", 1);
        register(map, "kia", GROUP_HYUNDAI_KIA, "悦达起亚 / 起亚进口官方车联",
                "起亚 悦达起亚 东风悦达起亚 kia kiaconnect uvo ubivelox qiya qy ev5 ev6 k3 k5 狮铂拓界 赛图斯 嘉华 索奈", 2);
        register(map, "genesis", GROUP_HYUNDAI_KIA, "现代汽车集团豪华品牌捷尼赛思",
                "捷尼赛思 genesis jienisaisi g70 g80 gv70 gv80", 3);
        register(map, "mazda", GROUP_MAZDA, "长安马自达悦马星空（新能源车系）",
                "马自达 长安马自达 悦马星空 mazda changanmazda yuemaxk mazida mzd ez6 ez-6 ez60 ez-60 cx5 cx-5 cx50 昂克赛拉", 1);
        register(map, "vwanhui", GROUP_VW_ANHUI, "大众安徽官方 App（ID. 与众）",
                "大众安徽 大众 与众 idunyx id与众 unyx vwanhui volkswagenanhui dssomobile dzah", 1);
        register(map, "ford", GROUP_FORD, "长安福特 / 江铃福特 / 福特进口官方车联",
                "福特 福特派 福特派互联 长安福特 江铃福特 ford fordpass fordpasscn fute ft 蒙迪欧 锐界 探险者 烈马 电马 mustang mache", 1);
        register(map, "lincoln", GROUP_FORD, "林肯中国官方车联 App",
                "林肯 林肯之道 林肯中国 lincoln lincolnway lincolnwaycn linken lk 冒险家 航海家 飞行家 领航员 z", 2);
        register(map, "ninebot", GROUP_TWO_WHEEL, "九号公司两轮电动车",
                "九号 九号出行 九号电动车 ninebot segway jiuhao 两轮 电动车 电摩", 1);
        register(map, "yadea", GROUP_TWO_WHEEL, "雅迪科技两轮电动车",
                "雅迪 雅迪智行 雅迪电动车 yadea yadi 两轮 电动车 电摩", 2);
        register(map, "tailg", GROUP_TWO_WHEEL, "台铃科技两轮电动车",
                "台铃 台铃智能 台铃电动车 tailg tailing 赤兔 超能 两轮 电动车 电摩", 3);
        register(map, "niu", GROUP_TWO_WHEEL, "牛电科技两轮电动车",
                "小牛 小牛电动 牛电科技 niu niucloud xiaoniu nqi uqi mqi fqi 两轮 电动车 电摩", 4);
        register(map, "jinjian", GROUP_TWO_WHEEL, "金箭科技两轮电动车",
                "金箭 金箭智行 金箭电动车 jinjian jjzx 两轮 电动车 电摩", 5);
        register(map, "aima", GROUP_TWO_WHEEL, "爱玛科技两轮电动车",
                "爱玛 爱玛出行 aima 两轮 电动车 电摩", 6);
        register(map, "luyuan", GROUP_TWO_WHEEL, "绿源两轮电动车",
                "绿源 绿源智能 luyuan 两轮 电动车 电摩", 7);
        register(map, "sunra", GROUP_TWO_WHEEL, "新日两轮电动车",
                "新日 新日出行 锂享出行 sunra lixfz xinri 两轮 电动车 电摩", 8);
        register(map, "xiaodao", GROUP_TWO_WHEEL, "小刀新能源两轮电动车",
                "小刀 小刀智行 xiaodao xdaoebike 两轮 电动车 电摩", 9);
        register(map, "benda", GROUP_TWO_WHEEL, "奔达摩托官方车联（浙江拾伍机车）",
                "奔达 奔达摩托 拾伍机车 benda bendamotor 金吉拉 灰石 拿破仑 黑旗 燎 两轮 摩托 机车", 10);
        register(map, "sundirohonda", GROUP_TWO_WHEEL, "新大洲本田摩托官方车联（两轮燃油/电动）",
                "新大洲本田 新大洲 新本 sundiro sundirohonda sdhonda ns125la ns125rx ns150g s07 ugo 两轮 摩托 踏板 电动车 电摩", 11);
        register(map, "cyclone", GROUP_TWO_WHEEL, "赛科龙摩托官方车联（重庆宗申机车）",
                "赛科龙 宗申 宗申机车 cyclone zongshen jczy rx600 ra401 rc401 rt3 rt2 re3 两轮 摩托 机车 踏板", 12);

        return Map.copyOf(map);
    }

    private static void register(
            Map<String, BrandMeta> map,
            String slug,
            AutomakerGroup group,
            String note,
            String searchKeywords,
            int orderInGroup) {
        map.put(normalizeSlug(slug), new BrandMeta(group, note, searchKeywords, orderInGroup));
    }

    static String normalizeSlug(String id) {
        return id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
    }

    static BrandMeta resolveMeta(String id, String displayName, String androidPackage) {
        return resolveMeta(id, displayName, androidPackage, VehicleType.CAR);
    }

    static BrandMeta resolveMeta(String id, String displayName, String androidPackage, VehicleType vehicleType) {
        String slug = normalizeSlug(id);
        BrandMeta direct = KNOWN_BRANDS.get(slug);
        if (direct != null) return direct;
        if (vehicleType == VehicleType.TWO_WHEEL) {
            return new BrandMeta(GROUP_TWO_WHEEL, "", "两轮 两轮电动车 电动车 电摩", 500);
        }

        String name = displayName == null ? "" : displayName.toLowerCase(Locale.ROOT);
        String pkg = androidPackage == null ? "" : androidPackage.toLowerCase(Locale.ROOT);
        String combined = slug + " " + name + " " + pkg;

        AutomakerGroup inferred = inferGroup(combined);
        return new BrandMeta(inferred, "", "", 500);
    }

    private static AutomakerGroup inferGroup(String combined) {
        if (containsAny(combined, "ninebot", "yadea", "niu", "tailg", "jinjian", "jjzx", "aima", "luyuan", "sunra", "xiaodao", "xdaoebike", "lixfz", "benda", "sundiro", "sundirohonda", "cyclone", "jczy", "zongshen", "九号", "雅迪", "小牛", "台铃", "金箭", "爱玛", "绿源", "新日", "小刀", "奔达", "新大洲", "新大洲本田", "赛科龙", "宗申")) {
            return GROUP_TWO_WHEEL;
        }
        if (containsAny(combined, "geely", "lynk", "zeekr", "volvo", "jidu", "jiyue", "polestar", "吉利", "领克", "极氪", "沃尔沃", "极越", "极星")) {
            return GROUP_GEELY;
        }
        if (containsAny(combined, "saic", "roewe", "feifan", "rising", "rcar", "immotors", "zhiji", "svw", "shanghaionstar", "onstar", "buick", "cadillac", "chevrolet", "wuling", "linglingbang", "baojun", "上汽", "名爵", "荣威", "飞凡", "智己", "别克", "凯迪拉克", "雪佛兰", "五菱", "宝骏", "安吉星")) {
            return GROUP_SAIC;
        }
        if (containsAny(combined, "chery", "jetour", "exeed", "icar", "freelander", "奇瑞", "捷途", "星途", "神行者")) {
            return GROUP_CHERY;
        }
        if (containsAny(combined, "mazda", "yuemaxk", "马自达", "悦马星空")) {
            return GROUP_MAZDA;
        }
        if (containsAny(combined, "vwanhui", "dssomobile", "大众安徽", "id.unyx", "idunyx", "与众")) {
            return GROUP_VW_ANHUI;
        }
        if (containsAny(combined, "hyundai", "bluelink", "kia", "uvo_c", "ubivelox", "genesis", "现代", "起亚", "捷尼赛思")) {
            return GROUP_HYUNDAI_KIA;
        }
        if (containsAny(combined, "changan", "deepal", "oushang", "qiyuan", "avatar", "avatr", "长安", "深蓝", "启源", "阿维塔")) {
            return GROUP_CHANGAN;
        }
        if (containsAny(combined, "dfmc", "dfpv", "dfcyc", "dffs", "dflq", "voyah", "yipai", "forthing", "nissaniov", "venucia", "fengshen", "dongfeng", "东风", "岚图", "奕派", "风行", "启辰", "风神", "猛士")) {
            return GROUP_DONGFENG;
        }
        if (containsAny(combined, "faw", "hongqi", "bestune", "jtclub", "一汽", "红旗", "奔腾", "捷达")) {
            return GROUP_FAW;
        }
        if (containsAny(combined, "gac", "aion", "trumpchi", "hyptec", "yongyou", "广汽", "埃安", "传祺", "昊铂", "丰云行")) {
            return GROUP_GAC;
        }
        if (containsAny(combined, "weilai", "nio", "onvo", "firefly", "蔚来", "乐道", "萤火虫")) {
            return GROUP_NIO;
        }
        if (containsAny(combined, "baic", "bjev", "beijingauto", "arcfox", "北汽", "极狐", "北京越野", "北京汽车")) {
            return GROUP_BAIC;
        }
        if (containsAny(combined, "byd", "denza", "fangchengbao", "yangwang", "比亚迪", "腾势", "方程豹", "仰望")) {
            return GROUP_BYD;
        }
        if (containsAny(combined, "gwm", "haval", "ora", "长城", "哈弗", "坦克", "魏牌", "欧拉")) {
            return GROUP_GWM;
        }
        if (containsAny(combined, "chehejia", "lixiang", "理想")) {
            return GROUP_LIXIANG;
        }
        if (containsAny(combined, "com.mi.car", "xiaomi", "小米汽车")) {
            return GROUP_XIAOMI;
        }
        if (containsAny(combined, "xiaopeng", "xpeng", "小鹏")) {
            return GROUP_XPENG;
        }
        if (containsAny(combined, "leapmotor", "零跑")) {
            return GROUP_LEAPMOTOR;
        }
        if (containsAny(combined, "seres", "landian", "aito", "app.huawei.auto", "赛力斯", "蓝电", "问界")) {
            return GROUP_SERES;
        }
        if (containsAny(combined, "hezhong", "nezha", "neta", "哪吒", "合众")) {
            return GROUP_HOZON;
        }
        if (containsAny(combined, "daimler", "mercedes", "奔驰", "梅赛德斯")) {
            return GROUP_MERCEDES;
        }
        if (containsAny(combined, "yinwang", "qiankun", "harmony", "乾崑", "鸿蒙智行")) {
            return GROUP_HARMONY;
        }
        if (containsAny(combined, "honda", "本田", "智导互联")) {
            return GROUP_HONDA;
        }
        if (containsAny(combined, "bmw", "宝马")) {
            return GROUP_BMW;
        }
        if (containsAny(combined, "tesla", "特斯拉")) {
            return GROUP_TESLA;
        }
        if (containsAny(combined, "ford", "fordpass", "lincoln", "福特", "林肯")) {
            return GROUP_FORD;
        }
        return GROUP_OTHER;
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) return true;
        }
        return false;
    }

    static String normalizeQuery(String rawQuery) {
        if (rawQuery == null) return "";
        return rawQuery.trim().replaceAll("\\s+", " ");
    }

    static boolean matchesQuery(Item item, String normalizedQuery) {
        if (normalizedQuery == null || normalizedQuery.isBlank()) return true;
        VehicleType itemType = item.onlineEntry() != null
                ? item.onlineEntry().vehicleType()
                : (item.installedExternal() != null ? item.installedExternal().vehicleType() : VehicleType.CAR);
        BrandMeta meta = resolveMeta(item.slug(), item.displayName(), item.androidPackage(), itemType);

        StringBuilder sb = new StringBuilder(256);
        appendField(sb, item.slug());
        appendField(sb, item.displayName());
        appendField(sb, item.androidPackage());
        appendField(sb, item.brandNote());
        appendField(sb, item.group().id());
        appendField(sb, item.group().title());
        appendField(sb, item.group().chipLabel());
        appendField(sb, meta.searchKeywords());
        if (itemType == VehicleType.TWO_WHEEL) {
            appendField(sb, "两轮 两轮电动车 电动车 电摩");
        }
        if (item.isBuiltIn()) {
            appendField(sb, "内置 内置品牌 开箱即用");
        } else {
            appendField(sb, "在线 适配包");
            if (item.installedExternal() != null) {
                appendField(sb, "已下载 已安装 本地");
            }
        }
        if (item.features() != null) {
            for (String feature : item.features()) {
                appendField(sb, feature);
                if ("无感钥匙".equals(feature)) {
                    appendField(sb, "蓝牙钥匙");
                }
            }
        }

        String rawHaystack = sb.toString().toLowerCase(Locale.ROOT);
        String compactHaystack = stripSeparators(rawHaystack);

        String[] tokens = normalizedQuery.toLowerCase(Locale.ROOT).split("\\s+");
        for (String token : tokens) {
            if (token.isEmpty()) continue;
            String compactToken = stripSeparators(token);
            boolean hit = rawHaystack.contains(token)
                    || (!compactToken.isEmpty() && compactHaystack.contains(compactToken));
            if (!hit) return false;
        }
        return true;
    }

    private static void appendField(StringBuilder sb, String value) {
        if (value != null && !value.isBlank()) {
            sb.append(value).append(' ');
        }
    }

    private static String stripSeparators(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '-' && c != '_' && c != '.' && c != '·' && c != '/' && !Character.isWhitespace(c)) {
                out.append(c);
            }
        }
        return out.toString();
    }

    static DirectoryView organize(
            List<BrandConfig> builtIns,
            List<BrandCatalog.Entry> catalogEntries,
            List<BrandConfig> installedExternal,
            SourceFilter sourceFilter,
            String selectedGroupId,
            String rawQuery) {
        SourceFilter resolvedSource = sourceFilter == null ? SourceFilter.ALL : sourceFilter;
        String normalizedQuery = normalizeQuery(rawQuery);
        List<BrandConfig> safeBuiltIns = builtIns == null ? List.of() : builtIns;
        List<BrandCatalog.Entry> safeCatalog = catalogEntries == null ? List.of() : catalogEntries;
        List<BrandConfig> safeInstalled = installedExternal == null ? List.of() : installedExternal;

        Map<String, BrandConfig> installedBySlug = new LinkedHashMap<>();
        for (BrandConfig ext : safeInstalled) {
            if (ext != null && ext.external() && ext.pack != null) {
                installedBySlug.put(normalizeSlug(ext.pack.id()), ext);
            }
        }

        List<Item> sourceCandidates = new ArrayList<>();
        int index = 0;

        if (resolvedSource == SourceFilter.ALL || resolvedSource == SourceFilter.BUILT_IN) {
            for (BrandConfig builtIn : safeBuiltIns) {
                if (builtIn == null) continue;
                String slug = normalizeSlug(builtIn.id);
                String displayName = builtIn == BrandConfig.GALAXY ? "吉利银河" : builtIn.name;
                List<String> features = builtIn == BrandConfig.GALAXY || builtIn == BrandConfig.LYNKCO
                        ? List.of("车况", "车控", "无感钥匙", "快捷磁贴", "语音")
                        : List.of("车况", "车控", "快捷磁贴", "语音");
                BrandMeta meta = resolveMeta(slug, displayName, builtIn.packageName);
                sourceCandidates.add(new Item(
                        ItemKind.BUILT_IN,
                        slug,
                        displayName,
                        builtIn.packageName,
                        features,
                        builtIn,
                        null,
                        null,
                        meta.group(),
                        meta.note(),
                        meta.orderInGroup(),
                        index++));
            }
        }

        if (resolvedSource == SourceFilter.ALL
                || resolvedSource == SourceFilter.ONLINE
                || resolvedSource == SourceFilter.INSTALLED) {
            boolean installedOnly = resolvedSource == SourceFilter.INSTALLED;
            Set<String> renderedSlugs = new LinkedHashSet<>();

            for (BrandCatalog.Entry entry : safeCatalog) {
                if (entry == null) continue;
                String slug = normalizeSlug(entry.id());
                BrandConfig installed = installedBySlug.get(slug);
                if (installedOnly && installed == null) continue;
                renderedSlugs.add(slug);
                BrandMeta meta = resolveMeta(slug, entry.name(), entry.androidPackage(), entry.vehicleType());
                sourceCandidates.add(new Item(
                        ItemKind.ONLINE,
                        slug,
                        entry.name(),
                        entry.androidPackage(),
                        entry.features(),
                        null,
                        entry,
                        installed,
                        meta.group(),
                        meta.note(),
                        meta.orderInGroup(),
                        index++));
            }

            for (BrandConfig localOnly : safeInstalled) {
                if (localOnly == null || !localOnly.external() || localOnly.pack == null) continue;
                String slug = normalizeSlug(localOnly.pack.id());
                if (renderedSlugs.contains(slug)) continue;
                List<String> derivedFeatures = BrandResourceCenter.deriveFeatures(localOnly.pack);
                BrandMeta meta = resolveMeta(slug, localOnly.name, localOnly.packageName, localOnly.vehicleType());
                sourceCandidates.add(new Item(
                        ItemKind.LOCAL_ONLY,
                        slug,
                        localOnly.name,
                        localOnly.packageName,
                        derivedFeatures,
                        null,
                        null,
                        localOnly,
                        meta.group(),
                        meta.note(),
                        meta.orderInGroup(),
                        index++));
            }
        }

        int sourceTotalCount = sourceCandidates.size();

        List<Item> queryMatched = new ArrayList<>();
        for (Item candidate : sourceCandidates) {
            if (matchesQuery(candidate, normalizedQuery)) {
                queryMatched.add(candidate);
            }
        }

        Map<String, List<Item>> byGroupPreChip = groupAndSort(queryMatched);
        List<GroupChip> groupChips = new ArrayList<>();
        for (List<Item> groupItems : byGroupPreChip.values()) {
            groupChips.add(new GroupChip(groupItems.get(0).group(), groupItems.size()));
        }

        String requestedGroup = selectedGroupId == null || selectedGroupId.isBlank()
                ? ALL_GROUPS : selectedGroupId.trim().toLowerCase(Locale.ROOT);
        String effectiveGroupId = ALL_GROUPS.equals(requestedGroup) || !byGroupPreChip.containsKey(requestedGroup)
                ? ALL_GROUPS : requestedGroup;

        List<GroupedSection> sections = new ArrayList<>();
        int matchedCount = 0;
        for (Map.Entry<String, List<Item>> groupEntry : byGroupPreChip.entrySet()) {
            if (!ALL_GROUPS.equals(effectiveGroupId) && !effectiveGroupId.equals(groupEntry.getKey())) {
                continue;
            }
            List<Item> items = groupEntry.getValue();
            List<Item> builtInGroupItems = new ArrayList<>();
            List<Item> externalGroupItems = new ArrayList<>();
            for (Item item : items) {
                if (item.isBuiltIn()) builtInGroupItems.add(item);
                else externalGroupItems.add(item);
            }
            sections.add(new GroupedSection(
                    items.get(0).group(),
                    List.copyOf(builtInGroupItems),
                    List.copyOf(externalGroupItems)));
            matchedCount += items.size();
        }

        return new DirectoryView(
                List.copyOf(groupChips),
                effectiveGroupId,
                List.copyOf(sections),
                matchedCount,
                sourceTotalCount,
                normalizedQuery);
    }

    private static Map<String, List<Item>> groupAndSort(List<Item> items) {
        List<Item> sorted = new ArrayList<>(items);
        sorted.sort(Comparator
                .comparingInt((Item item) -> item.group().order())
                .thenComparingInt(item -> item.isBuiltIn() ? 0 : 1)
                .thenComparingInt(Item::orderInGroup)
                .thenComparingInt(Item::sourceIndex));

        Map<String, List<Item>> grouped = new LinkedHashMap<>();
        for (Item item : sorted) {
            grouped.computeIfAbsent(item.group().id(), ignored -> new ArrayList<>()).add(item);
        }
        return grouped;
    }

    enum ExistingMatchSource {
        BUILT_IN,
        INSTALLED_PACK,
        CACHED_CATALOG,
        PUBLISHED_REGISTRY
    }

    record ExistingBrandMatch(
            ExistingMatchSource source,
            String slug,
            String displayName,
            String androidPackage,
            AutomakerGroup group) {
        boolean isReadyOnDevice() {
            return source == ExistingMatchSource.BUILT_IN
                    || source == ExistingMatchSource.INSTALLED_PACK;
        }

        String pickerBadgeTag() {
            return switch (source) {
                case BUILT_IN -> " [已内置]";
                case INSTALLED_PACK -> " [已安装适配包]";
                case CACHED_CATALOG, PUBLISHED_REGISTRY -> " [已有在线适配包]";
            };
        }
    }

    private record PublishedBrandRef(String slug, String displayName, String androidPackage, VehicleType vehicleType) {}

    private static final Pattern EMBEDDED_PACKAGE_TOKEN =
            Pattern.compile("(?<![A-Za-z0-9_./])([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+)(?![A-Za-z0-9_.])");

    private static final Map<String, PublishedBrandRef> KNOWN_PUBLISHED_PACKAGES = createKnownPublishedPackages();

    private static Map<String, PublishedBrandRef> createKnownPublishedPackages() {
        Map<String, PublishedBrandRef> map = new LinkedHashMap<>();
        registerPublished(map, "lixiang", "理想汽车", "com.chehejia.oc.m01");
        registerPublished(map, "deepal", "深蓝汽车", "deepal.com.cn.app");
        registerPublished(map, "changan", "长安引力域", "com.changan.uni");
        registerPublished(map, "gwm", "长城汽车", "com.gwm.fusion");
        registerPublished(map, "nio", "蔚来", "cn.com.weilaihui3");
        registerPublished(map, "onvo", "乐道", "com.nio.alps");
        registerPublished(map, "leapmotor", "零跑", "com.dahua.leapmotor");
        registerPublished(map, "voyah", "岚图", "com.voyah.fassistant");
        registerPublished(map, "byd", "比亚迪", "com.byd.aeri.caranywhere");
        registerPublished(map, "chery", "奇瑞汽车", "com.digitalmall.chery");
        registerPublished(map, "avatr", "阿维塔", "com.avatar.buyer.client");
        registerPublished(map, "xpeng", "小鹏汽车", "com.xiaopeng.mycarinfo");
        registerPublished(map, "mg", "MG", "com.saicmotor.mg");
        registerPublished(map, "xiaomi", "小米汽车", "com.mi.car.mobile");
        registerPublished(map, "qiyuan", "长安启源", "com.changan.oushangCos1");
        registerPublished(map, "volvo", "沃尔沃", "cn.volvo.vcc");
        registerPublished(map, "roewe", "荣威", "com.saicmotor.tocapp");
        registerPublished(map, "firefly", "萤火虫", "com.nio.fy");
        registerPublished(map, "zhiji", "智己汽车", "com.immotors.lapp");
        registerPublished(map, "hongqi", "红旗", "com.sunao.qm.qm_android");
        registerPublished(map, "icar", "iCAR", "com.chery.icar");
        registerPublished(map, "yipai", "东风奕派", "com.dfmc.dfpv.sapp");
        registerPublished(map, "arcfox", "极狐", "com.bjev.arcfox");
        registerPublished(map, "aion", "广汽埃安", "com.gacne.www");
        registerPublished(map, "trumpchi", "广汽传祺", "com.cloudy.component");
        registerPublished(map, "svw", "上汽大众", "com.svw.sc.mos");
        registerPublished(map, "jiyue", "极越汽车", "com.jiduauto.app");
        registerPublished(map, "wuling", "五菱汽车", "com.cloudy.linglingbang");
        registerPublished(map, "jetour", "捷途汽车", "com.jetour.traveller");
        registerPublished(map, "mercedes", "梅赛德斯-奔驰", "com.daimler.ris.mercedesme.cn.android");
        registerPublished(map, "buick", "别克", "com.buick");
        registerPublished(map, "exeed", "星途汽车", "com.chery.exeed");
        registerPublished(map, "nissan", "东风日产", "com.szlanyou.nissaniov");
        registerPublished(map, "venucia", "启辰", "com.szlanyou.iov");
        registerPublished(map, "neta", "哪吒汽车", "com.hezhong.nezha");
        registerPublished(map, "cheryqq", "奇瑞QQ", "com.chery.app.qq");
        registerPublished(map, "landian", "赛力斯蓝电", "intl.seres.app.blue_e");
        registerPublished(map, "fengyunxing", "丰云行", "com.yongyou");
        registerPublished(map, "fawvw", "一汽大众", "com.timanetworks.android.faw.vw.aftermarket.release");
        registerPublished(map, "baic", "北京越野", "cn.com.beijingauto.offroad");
        registerPublished(map, "forthing", "东风风行", "com.dflq.aifx");
        registerPublished(map, "bestune", "奔腾", "com.qm.dms.mobile.jtclub");
        registerPublished(map, "qiankun", "华为乾崑", "com.yinwang.qiankunapp");
        registerPublishedTwoWheel(map, "ninebot", "九号出行", "cn.ninebot.ninebot");
        registerPublishedTwoWheel(map, "yadea", "雅迪智行", "com.yadea.smartmoto");
        registerPublished(map, "baojun", "宝骏汽车+", "com.sgmw.baojunplus");
        registerPublished(map, "hondaconnect", "智导互联", "com.honda.vspAppAndroid");
        registerPublishedTwoWheel(map, "tailg", "台铃智能", "com.tailg.run.intelligence");
        registerPublishedTwoWheel(map, "niu", "小牛电动", "com.niu.cloud");
        registerPublished(map, "bluelink", "现代 Bluelink", "com.ubivelox.bluelink_c");
        registerPublished(map, "kia", "起亚 Kia Connect", "com.ubivelox.uvo_c");
        registerPublished(map, "mazda", "长安马自达", "com.cma.yuemaxk");
        registerPublishedTwoWheel(map, "jinjian", "金箭智行", "com.jinjiankjjt.jjzx");
        registerPublished(map, "onstar", "安吉星", "com.shanghaionstar");
        registerPublished(map, "vwanhui", "大众安徽", "com.dssomobile.oneApp");
        registerPublished(map, "feifan", "飞凡汽车", "com.saicmotor.r");
        registerPublished(map, "fengshen", "东风风神", "com.dfcyc.app.dffs");
        registerPublished(map, "ford", "福特派互联", "com.ford.fordpasscn");
        registerPublished(map, "lincoln", "林肯之道", "com.lincoln.lincolnwaycn");
        registerPublishedTwoWheel(map, "benda", "奔达", "com.benda.motor");
        registerPublished(map, "freelander", "FREELANDER神行者", "com.chery.app.fr");
        registerPublishedTwoWheel(map, "sundirohonda", "新大洲本田", "com.sundirohonda.app");
        registerPublished(map, "hyptec", "广汽昊铂", "com.aion.hyperapp");
        registerPublishedTwoWheel(map, "cyclone", "赛科龙", "com.jczy.cyclone");
        registerPublished(map, "aito", "AITO 问界", "app.huawei.auto");
        return Map.copyOf(map);
    }

    private static void registerPublished(Map<String, PublishedBrandRef> map,
                                          String slug, String displayName, String androidPackage) {
        map.put(androidPackage.toLowerCase(Locale.ROOT),
                new PublishedBrandRef(normalizeSlug(slug), displayName, androidPackage, VehicleType.CAR));
    }

    private static void registerPublishedTwoWheel(Map<String, PublishedBrandRef> map,
                                                  String slug, String displayName, String androidPackage) {
        map.put(androidPackage.toLowerCase(Locale.ROOT),
                new PublishedBrandRef(normalizeSlug(slug), displayName, androidPackage, VehicleType.TWO_WHEEL));
    }

    /**
     * Checks whether a given official app {@code packageName} is already supported via built-in
     * brands, locally installed {@code .brandpack}s, locally cached {@code brand-catalog.json}, or
     * the known published brand-pack registry (offline fallback when Cloudflare timed out).
     */
    static ExistingBrandMatch findExistingBrandByPackage(
            String rawPackageName,
            List<BrandConfig> builtIns,
            List<BrandConfig> installedExternal,
            List<BrandCatalog.Entry> cachedCatalog) {
        if (rawPackageName == null) return null;
        String pkg = rawPackageName.trim();
        if (pkg.isEmpty()) return null;

        if (builtIns != null) {
            for (BrandConfig builtIn : builtIns) {
                if (builtIn != null && builtIn.packageName != null
                        && builtIn.packageName.equalsIgnoreCase(pkg)) {
                    String slug = normalizeSlug(builtIn.id);
                    String displayName = builtIn == BrandConfig.GALAXY ? "吉利银河" : builtIn.name;
                    BrandMeta meta = resolveMeta(slug, displayName, builtIn.packageName, builtIn.vehicleType());
                    return new ExistingBrandMatch(
                            ExistingMatchSource.BUILT_IN, slug, displayName, builtIn.packageName, meta.group());
                }
            }
        }

        if (installedExternal != null) {
            for (BrandConfig ext : installedExternal) {
                if (ext != null && ext.external() && ext.packageName != null
                        && ext.packageName.equalsIgnoreCase(pkg)) {
                    String slug = normalizeSlug(ext.pack != null ? ext.pack.id() : ext.id);
                    BrandMeta meta = resolveMeta(slug, ext.name, ext.packageName, ext.vehicleType());
                    return new ExistingBrandMatch(
                            ExistingMatchSource.INSTALLED_PACK, slug, ext.name, ext.packageName, meta.group());
                }
            }
        }

        if (cachedCatalog != null) {
            for (BrandCatalog.Entry entry : cachedCatalog) {
                if (entry != null && entry.androidPackage() != null
                        && entry.androidPackage().equalsIgnoreCase(pkg)) {
                    String slug = normalizeSlug(entry.id());
                    BrandMeta meta = resolveMeta(slug, entry.name(), entry.androidPackage(), entry.vehicleType());
                    return new ExistingBrandMatch(
                            ExistingMatchSource.CACHED_CATALOG, slug, entry.name(), entry.androidPackage(), meta.group());
                }
            }
        }

        PublishedBrandRef published = KNOWN_PUBLISHED_PACKAGES.get(pkg.toLowerCase(Locale.ROOT));
        if (published != null) {
            BrandMeta meta = resolveMeta(
                    published.slug(), published.displayName(), published.androidPackage(), published.vehicleType());
            return new ExistingBrandMatch(
                    ExistingMatchSource.PUBLISHED_REGISTRY,
                    published.slug(),
                    published.displayName(),
                    published.androidPackage(),
                    meta.group());
        }
        return null;
    }

    static ExistingBrandMatch findExistingBrandInText(
            String freeText,
            List<BrandConfig> builtIns,
            List<BrandConfig> installedExternal,
            List<BrandCatalog.Entry> cachedCatalog) {
        if (freeText == null || freeText.isBlank()) return null;
        Matcher matcher = EMBEDDED_PACKAGE_TOKEN.matcher(freeText);
        while (matcher.find()) {
            ExistingBrandMatch match = findExistingBrandByPackage(
                    matcher.group(1), builtIns, installedExternal, cachedCatalog);
            if (match != null) return match;
        }
        return null;
    }

    static String buildExistingBrandGuidanceMessage(ExistingBrandMatch match) {
        if (match == null) return "";
        if (match.source() == ExistingMatchSource.BUILT_IN) {
            return "「" + match.displayName() + "」（" + match.androidPackage()
                    + "）已内置在口袋车控中，无需提交未收录申请或下载适配包，直接前往「品牌资源中心」切换或添加即可使用。\n\n"
                    + "若绑定小组件后遇到按钮未识别或车况不刷新，请改选「控车与组件」分类提交反馈。";
        }
        if (match.source() == ExistingMatchSource.INSTALLED_PACK) {
            return "本机已下载安装「" + match.displayName() + "」适配包（" + match.androidPackage()
                    + "），无需提交未收录申请，直接前往「品牌资源中心」切换或添加该座驾即可。\n\n"
                    + "若绑定小组件后遇到按钮未识别或车况不刷新，请改选「控车与组件」分类提交反馈。";
        }
        return "口袋车控已支持「" + match.displayName() + "」官方小组件适配包（包名 " + match.androidPackage()
                + "），无需重复申请未收录适配：\n\n"
                + "• 在线下载：打开「品牌资源中心」搜索「" + match.displayName() + "」直接下载；\n"
                + "• 夸克网盘手动导入（目录超时推荐）：打开夸克网盘 → 进入「"
                + BrandCatalog.QUARK_BRAND_PACK_FOLDER + "」文件夹 → 下载 "
                + match.slug() + " 适配包（.brandpack）→ 在品牌资源中心点击「导入本地 .brandpack」即可安装。";
    }
}
