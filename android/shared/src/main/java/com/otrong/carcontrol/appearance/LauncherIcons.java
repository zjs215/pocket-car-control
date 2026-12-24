package com.otrong.carcontrol.appearance;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.CheckedTextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;

public final class LauncherIcons {
    public static final String ALIAS_SCOOTER_PURPLE = "com.garage.bandcontrol.LauncherIconScooterPurple";
    public static final String ALIAS_SCOOTER_MINT = "com.garage.bandcontrol.LauncherIconScooterMint";
    public static final String ALIAS_MONO = "com.garage.bandcontrol.LauncherIconMono";
    public static final String ALIAS_CORAL = "com.garage.bandcontrol.LauncherIconCoral";
    public static final String ALIAS_COBALT = "com.garage.bandcontrol.LauncherIconCobalt";

    public record Option(String aliasName, String title, int iconRes) {}

    private LauncherIcons() {}

    public static List<Option> defaultOptions(String defaultAlias, int purple, int mono, int coral, int cobalt) {
        return List.of(
                new Option(defaultAlias, "紫色软胶", purple),
                new Option(ALIAS_MONO, "黑白几何", mono),
                new Option(ALIAS_CORAL, "红色复古", coral),
                new Option(ALIAS_COBALT, "钴蓝折角", cobalt));
    }

    public static List<Option> phoneOptions(String defaultAlias, int purple, int scooterPurple, int scooterMint,
                                            int mono, int coral, int cobalt) {
        return List.of(
                new Option(defaultAlias, "紫色软胶", purple),
                new Option(ALIAS_SCOOTER_PURPLE, "紫色两轮", scooterPurple),
                new Option(ALIAS_SCOOTER_MINT, "薄荷两轮", scooterMint),
                new Option(ALIAS_MONO, "黑白几何", mono),
                new Option(ALIAS_CORAL, "红色复古", coral),
                new Option(ALIAS_COBALT, "钴蓝折角", cobalt));
    }

    public static void show(Context context, ThemeDialogs dialogs, String defaultAlias,
                            int purple, int mono, int coral, int cobalt) {
        show(context, dialogs, defaultAlias, purple, mono, coral, cobalt, () -> {});
    }

    public static String currentTitle(Context context, String defaultAlias) {
        return currentTitle(context, defaultOptions(defaultAlias, 0, 0, 0, 0));
    }

    public static String currentTitle(Context context, List<Option> options) {
        List<ComponentName> aliases = aliases(context, options);
        PackageManager packages = context.getPackageManager();
        return resolveCurrentTitle(options, index -> packages.getComponentEnabledSetting(aliases.get(index)));
    }

    public static void show(Context context, ThemeDialogs dialogs, String defaultAlias,
                            int purple, int mono, int coral, int cobalt, Runnable onChange) {
        show(context, dialogs, defaultOptions(defaultAlias, purple, mono, coral, cobalt), onChange);
    }

    public static void show(Context context, ThemeDialogs dialogs, List<Option> options, Runnable onChange) {
        List<ComponentName> aliases = aliases(context, options);
        PackageManager packages = context.getPackageManager();
        int selected = resolveSelectedIndex(options, index -> packages.getComponentEnabledSetting(aliases.get(index)));
        String[] titles = options.stream().map(Option::title).toArray(String[]::new);
        Context themed = dialogs.context();
        int size = Math.round(32 * themed.getResources().getDisplayMetrics().density);
        var choices = new ArrayAdapter<String>(themed, android.R.layout.select_dialog_singlechoice, titles) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                CheckedTextView item = (CheckedTextView) super.getView(position, convertView, parent);
                Drawable preview = themed.getDrawable(options.get(position).iconRes());
                if (preview != null) {
                    preview.setBounds(0, 0, size, size);
                }
                item.setCompoundDrawablesRelative(preview, null, null, null);
                item.setCompoundDrawablePadding(size / 3);
                return item;
            }
        };
        dialogs.builder().setTitle("桌面图标")
                .setSingleChoiceItems(choices, selected, (dialog, choice) -> {
                    if (choice != selected) {
                        select(packages, aliases, choice);
                        onChange.run();
                        Toast.makeText(context, "桌面图标已切换", Toast.LENGTH_SHORT).show();
                    }
                    dialog.dismiss();
                })
                .setNegativeButton("关闭", null).show();
    }

    public static int resolveSelectedIndex(List<Option> options, IntUnaryOperator enabledStateAt) {
        for (int i = 1; i < options.size(); i++) {
            if (enabledStateAt.applyAsInt(i) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                return i;
            }
        }
        return 0;
    }

    public static String resolveCurrentTitle(List<Option> options, IntUnaryOperator enabledStateAt) {
        return options.get(resolveSelectedIndex(options, enabledStateAt)).title();
    }

    private static List<ComponentName> aliases(Context context, List<Option> options) {
        String appId = context.getPackageName();
        var list = new ArrayList<ComponentName>(options.size());
        for (Option option : options) {
            list.add(new ComponentName(appId, option.aliasName()));
        }
        return List.copyOf(list);
    }

    private static void select(PackageManager packages, List<ComponentName> aliases, int choice) {
        int flags = PackageManager.DONT_KILL_APP;
        int enabled = PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
        int disabled = PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        if (Build.VERSION.SDK_INT >= 33) {
            var changes = new ArrayList<PackageManager.ComponentEnabledSetting>(aliases.size());
            for (int i = 0; i < aliases.size(); i++) {
                changes.add(new PackageManager.ComponentEnabledSetting(aliases.get(i), i == choice ? enabled : disabled, flags));
            }
            packages.setComponentEnabledSettings(changes);
            return;
        }
        // Enable the new entry first so the launcher always has an icon during the switch.
        packages.setComponentEnabledSetting(aliases.get(choice), enabled, flags);
        for (int i = 0; i < aliases.size(); i++) {
            if (i != choice) packages.setComponentEnabledSetting(aliases.get(i), disabled, flags);
        }
    }
}
