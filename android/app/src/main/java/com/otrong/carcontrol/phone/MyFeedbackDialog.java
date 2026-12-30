package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Native dark/light adaptive MIUIX dialog for "我的反馈" (My Feedback): displays locally stored
 * zero-account feedback submissions, real-time processing status pills, developer reply callouts,
 * cross-device recovery by {@code FB-YYMMDD-XXXX#<userToken>}, and 1-tap follow-up submission.
 */
final class MyFeedbackDialog {
    private MyFeedbackDialog() {}

    static void attachHeaderEntryCard(Activity activity,
                                      GarageApp app,
                                      ThemeDialogs dialogs,
                                      FeedbackDialog.Host host,
                                      LinearLayout parentBody,
                                      Supplier<AlertDialog> parentDialogRef) {
        ThemeStyles.Palette palette = dialogs.palette();
        List<FeedbackHistoryStore.Entry> entries = FeedbackHistoryStore.load(activity);
        int unread = FeedbackHistoryStore.countUnread(entries);

        LinearLayout bar = makeCard(activity, palette, unread > 0);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(activity, 12), dp(activity, 9), dp(activity, 12), dp(activity, 9));

        LinearLayout textCol = new LinearLayout(activity);
        textCol.setOrientation(LinearLayout.VERTICAL);

        String titleText = unread > 0
                ? ("我的反馈 · " + unread + " 条新回复或进度更新")
                : (entries.isEmpty() ? "我的反馈" : ("我的反馈 (" + entries.size() + ")"));
        textCol.addView(makeText(activity, titleText, 13f,
                unread > 0 ? palette.accent() : palette.ink(), true));

        String subText = entries.isEmpty()
                ? "查看历史处理进度与开发者回复，支持凭码找回"
                : ("最新单号 " + entries.get(0).feedbackId() + " · 状态：" + entries.get(0).status());
        addWithTopMargin(textCol, makeText(activity, subText, 11.5f, palette.muted(), false),
                dp(activity, 2));

        bar.addView(textCol, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView actionLabel = makeText(activity, "查看 →", 12.5f, palette.accent(), true);
        actionLabel.setPadding(dp(activity, 8), dp(activity, 4), 0, dp(activity, 4));
        bar.addView(actionLabel);

        HandheldMotion.attachSpringPress(bar);
        bar.setOnClickListener(v -> {
            AlertDialog current = parentDialogRef == null ? null : parentDialogRef.get();
            if (current != null && current.isShowing()) {
                current.dismiss();
            }
            show(activity, app, dialogs, host, null);
        });

        addWithTopMargin(parentBody, bar, dp(activity, 10));
    }

    static void show(Activity activity,
                     GarageApp app,
                     ThemeDialogs dialogs,
                     FeedbackDialog.Host host,
                     Runnable onHistoryChanged) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;

        ThemeStyles.Palette palette = dialogs.palette();
        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout root = new LinearLayout(dialogs.context());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(activity, 24), dp(activity, 8), dp(activity, 24), dp(activity, 8));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = dialogs.builder()
                .setTitle("我的反馈")
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .setNeutralButton("提交新反馈", (d, w) -> FeedbackDialog.show(
                        activity, app, dialogs, host, "",
                        FeedbackUploader.Category.CONTROL, "", "", true))
                .setPositiveButton("刷新进度", null)
                .show();
        ThemeDialogs.bindRotaryScroll(dialog, scroll);

        Button refreshBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        final boolean[] syncing = new boolean[]{false};
        final Set<String> sessionHighlightedIds = new HashSet<>();

        Runnable notifyChanged = () -> {
            if (onHistoryChanged != null) {
                onHistoryChanged.run();
            }
        };

        final Runnable[] renderRef = new Runnable[]{null};
        renderRef[0] = () -> {
            root.removeAllViews();
            List<FeedbackHistoryStore.Entry> entries = FeedbackHistoryStore.load(activity);
            for (FeedbackHistoryStore.Entry e : entries) {
                if (e.unread()) {
                    sessionHighlightedIds.add(e.feedbackId());
                }
            }
            if (FeedbackHistoryStore.countUnread(entries) > 0) {
                entries = FeedbackHistoryStore.markAllRead(activity);
                notifyChanged.run();
            }

            LinearLayout headerRow = makeRow(activity);
            headerRow.setGravity(Gravity.CENTER_VERTICAL);
            String hint = syncing[0]
                    ? "正在加密同步最新处理状态与开发者回复…"
                    : (entries.isEmpty()
                            ? "免账号保存本机反馈记录，支持凭找回码恢复"
                            : ("共 " + entries.size() + " 条记录 · 自动同步处理进度与回复"));
            headerRow.addView(makeText(activity, hint, 12.5f, palette.muted(), false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView recoverBtn = makeActionLink(activity, "凭码找回", palette.accent());
            recoverBtn.setOnClickListener(v -> showRecoverDialog(activity, dialogs, () -> {
                notifyChanged.run();
                renderRef[0].run();
            }));
            headerRow.addView(recoverBtn);
            root.addView(headerRow);

            if (entries.isEmpty()) {
                LinearLayout emptyCard = makeCard(activity, palette, false);
                emptyCard.addView(makeText(activity, "暂无历史反馈记录", 13.5f, palette.ink(), true));
                TextView desc = makeText(activity,
                        "在本机提交的意见反馈会自动保存在此处，无需登录账号即可随时跟进处理状态（待排查 / 跟进中 / 已提PR / 已发布）与开发者回复。\n\n若曾卸载重装应用，可点击右上角「凭码找回」粘贴之前备份的找回码。",
                        12.5f, palette.muted(), false);
                desc.setLineSpacing(dp(activity, 3), 1f);
                addWithTopMargin(emptyCard, desc, dp(activity, 6));

                Button newBtn = makeFilledButton(activity, "去提交新反馈", palette);
                newBtn.setOnClickListener(v -> {
                    dialog.dismiss();
                    FeedbackDialog.show(activity, app, dialogs, host, "",
                            FeedbackUploader.Category.CONTROL, "", "", true);
                });
                addWithTopMargin(emptyCard, newBtn, dp(activity, 10));
                addWithTopMargin(root, emptyCard, dp(activity, 8));
                return;
            }

            boolean dayMode = MiuixUiPrimitives.isDayPalette(palette);
            for (FeedbackHistoryStore.Entry entry : entries) {
                boolean isHighlighted = sessionHighlightedIds.contains(entry.feedbackId());
                LinearLayout card = makeCard(activity, palette, entry.hasReply() || isHighlighted);

                LinearLayout topRow = makeRow(activity);
                topRow.setGravity(Gravity.CENTER_VERTICAL);
                String brandPart = entry.displayBrand();
                String cardTitle = brandPart.isEmpty()
                        ? entry.category().label
                        : (entry.category().label + " · " + brandPart);
                topRow.addView(makeText(activity, cardTitle, 13.5f, palette.ink(), true),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                if (isHighlighted) {
                    TextView newBadge = makeBadgePill(activity, "新更新", palette.accent());
                    LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    badgeLp.setMarginEnd(dp(activity, 6));
                    topRow.addView(newBadge, badgeLp);
                }

                int statusColor = FeedbackHistoryStore.statusBadgeColor(entry.status(), dayMode);
                topRow.addView(makeBadgePill(activity, entry.status(), statusColor));
                card.addView(topRow);

                String timeStr = FeedbackHistoryStore.formatTimestampMs(entry.createdAtMs());
                String metaText = timeStr.isEmpty()
                        ? ("单号 " + entry.feedbackId())
                        : ("单号 " + entry.feedbackId() + " · " + timeStr);
                addWithTopMargin(card, makeText(activity, metaText, 11.5f, palette.muted(), false),
                        dp(activity, 4));

                if (!entry.summary().isEmpty()) {
                    TextView summaryView = makeText(activity, entry.summary(), 13f, palette.ink(), false);
                    summaryView.setLineSpacing(dp(activity, 2.5f), 1f);
                    summaryView.setTextIsSelectable(true);
                    addWithTopMargin(card, summaryView, dp(activity, 6));
                }

                if (entry.hasReply()) {
                    LinearLayout replyBox = makeReplyCalloutCard(activity, palette);
                    LinearLayout replyHead = makeRow(activity);
                    replyHead.setGravity(Gravity.CENTER_VERTICAL);
                    String replyTime = entry.repliedAtSec() > 0L
                            ? FeedbackHistoryStore.formatTimestampMs(entry.repliedAtSec() * 1000L)
                            : "";
                    String replyLabel = replyTime.isEmpty()
                            ? "开发者回复"
                            : ("开发者回复 · " + replyTime);
                    replyHead.addView(makeText(activity, replyLabel, 12f, palette.accent(), true),
                            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    TextView copyReplyBtn = makeText(activity, "复制回复", 11.5f, palette.accent(), true);
                    copyReplyBtn.setPadding(dp(activity, 8), dp(activity, 2), 0, dp(activity, 2));
                    copyReplyBtn.setOnClickListener(v -> {
                        copyToClipboard(activity, "口袋车控官方回复", entry.replyContent());
                        Toast.makeText(activity, "已复制开发者回复内容", Toast.LENGTH_SHORT).show();
                    });
                    replyHead.addView(copyReplyBtn);
                    replyBox.addView(replyHead);

                    TextView replyBody = makeText(activity, entry.replyContent(), 13f, palette.ink(), false);
                    replyBody.setLineSpacing(dp(activity, 3), 1f);
                    replyBody.setTextIsSelectable(true);
                    addWithTopMargin(replyBox, replyBody, dp(activity, 5));
                    addWithTopMargin(card, replyBox, dp(activity, 8));
                } else {
                    String statusHint = entry.canQueryRemote()
                            ? FeedbackHistoryStore.statusHintWithoutReply(entry.status())
                            : "旧版提交记录（未含在线查询码），可在交流群凭单号查询进度";
                    addWithTopMargin(card, makeText(activity, statusHint, 12f, palette.muted(), false),
                            dp(activity, 7));
                }

                LinearLayout actions = makeRow(activity);
                actions.setGravity(Gravity.CENTER_VERTICAL);

                String copyLabel = entry.canQueryRemote() ? "复制找回码" : "复制单号";
                TextView copyBtn = makeActionLink(activity, copyLabel, palette.accent());
                copyBtn.setPadding(0, dp(activity, 6), dp(activity, 14), dp(activity, 2));
                copyBtn.setOnClickListener(v -> {
                    copyToClipboard(activity, "口袋车控反馈找回码", entry.recoveryCode());
                    String tip = entry.canQueryRemote()
                            ? "已复制单号与找回码（重装应用后可凭此恢复）"
                            : ("已复制反馈单号 " + entry.feedbackId());
                    Toast.makeText(activity, tip, Toast.LENGTH_SHORT).show();
                });
                actions.addView(copyBtn);

                TextView followUpBtn = makeActionLink(activity, "补充反馈", palette.accent());
                followUpBtn.setPadding(0, dp(activity, 6), dp(activity, 14), dp(activity, 2));
                followUpBtn.setOnClickListener(v -> {
                    dialog.dismiss();
                    String prefill = "【关联单号 " + entry.feedbackId() + "】 ";
                    FeedbackDialog.show(activity, app, dialogs, host, "",
                            entry.category(), prefill, "", true);
                });
                actions.addView(followUpBtn);

                View flex = new View(dialogs.context());
                actions.addView(flex, new LinearLayout.LayoutParams(0, 1, 1f));

                TextView removeBtn = makeActionLink(activity, "移除", palette.muted());
                removeBtn.setPadding(dp(activity, 8), dp(activity, 6), 0, dp(activity, 2));
                removeBtn.setOnClickListener(v -> dialogs.builder()
                        .setTitle("移除本机记录")
                        .setMessage("确定从本机列表移除 " + entry.feedbackId() + " 吗？\n"
                                + (entry.canQueryRemote()
                                        ? "移除前建议先点击「复制找回码」，后续仍可随时凭码找回。"
                                        : "移除后将不再在此列表显示。"))
                        .setNegativeButton("取消", null)
                        .setPositiveButton("移除", (d, w) -> {
                            FeedbackHistoryStore.removeById(activity, entry.feedbackId());
                            sessionHighlightedIds.remove(entry.feedbackId());
                            notifyChanged.run();
                            renderRef[0].run();
                        })
                        .show());
                actions.addView(removeBtn);

                addWithTopMargin(card, actions, dp(activity, 4));
                addWithTopMargin(root, card, dp(activity, 8));
            }
        };

        Runnable triggerSync = () -> {
            if (syncing[0]) return;
            List<FeedbackHistoryStore.Entry> current = FeedbackHistoryStore.load(activity);
            if (!FeedbackHistoryStore.hasRemoteQueryableEntries(current)) {
                Toast.makeText(activity, "当前暂无可在线同步的反馈记录", Toast.LENGTH_SHORT).show();
                return;
            }
            syncing[0] = true;
            if (refreshBtn != null) {
                refreshBtn.setEnabled(false);
                refreshBtn.setText("正在同步…");
            }
            renderRef[0].run();

            Thread worker = new Thread(() -> {
                FeedbackUploader.StatusQueryResult res = FeedbackUploader.fetchStatuses(current);
                activity.runOnUiThread(() -> {
                    syncing[0] = false;
                    if (activity.isFinishing() || activity.isDestroyed() || !dialog.isShowing()) return;
                    if (refreshBtn != null) {
                        refreshBtn.setEnabled(true);
                        refreshBtn.setText("刷新进度");
                    }
                    if (res.success()) {
                        FeedbackHistoryStore.MergeOutcome merged = FeedbackHistoryStore.applyRemoteStatuses(
                                activity, res.items(), System.currentTimeMillis());
                        for (FeedbackHistoryStore.Entry e : merged.entries()) {
                            if (e.unread()) sessionHighlightedIds.add(e.feedbackId());
                        }
                        notifyChanged.run();
                        renderRef[0].run();
                        String msg = merged.changedCount() > 0
                                ? ("已更新 " + merged.changedCount() + " 条反馈状态或回复")
                                : "已是最新进度";
                        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show();
                    } else {
                        renderRef[0].run();
                        Toast.makeText(activity, res.message(), Toast.LENGTH_SHORT).show();
                    }
                });
            }, "pcc-my-feedback-sync");
            worker.setDaemon(true);
            worker.start();
        };

        renderRef[0].run();
        if (refreshBtn != null) {
            refreshBtn.setOnClickListener(v -> triggerSync.run());
        }

        if (FeedbackHistoryStore.hasRemoteQueryableEntries(FeedbackHistoryStore.load(activity))) {
            triggerSync.run();
        }
    }

    private static void showRecoverDialog(Activity activity,
                                          ThemeDialogs dialogs,
                                          Runnable onRecovered) {
        ThemeStyles.Palette palette = dialogs.palette();
        LinearLayout box = new LinearLayout(dialogs.context());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(activity, 24), dp(activity, 8), dp(activity, 24), dp(activity, 4));

        TextView tip = makeText(activity,
                "粘贴提交反馈后备份的找回码（格式：FB-YYMMDD-XXXX#32位查询码），即可在本机恢复历史反馈与开发者回复。",
                12.5f, palette.muted(), false);
        tip.setLineSpacing(dp(activity, 2.5f), 1f);
        box.addView(tip);

        EditText codeInput = new EditText(dialogs.context());
        dialogs.styleInput(codeInput);
        codeInput.setSingleLine(false);
        codeInput.setMaxLines(3);
        codeInput.setHint("FB-261224-XXXX#0123456789abcdef...");
        addWithTopMargin(box, codeInput, dp(activity, 10));

        AlertDialog recoverDialog = dialogs.builder()
                .setTitle("凭找回码恢复反馈")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("验证并找回", null)
                .show();

        Button confirmBtn = recoverDialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (confirmBtn != null) {
            confirmBtn.setOnClickListener(v -> {
                String raw = codeInput.getText() == null ? "" : codeInput.getText().toString();
                FeedbackHistoryStore.RecoveryTicket ticket =
                        FeedbackHistoryStore.parseRecoveryInput(raw);
                if (!ticket.isValid()) {
                    Toast.makeText(activity,
                            "未识别到完整的「反馈单号 + 32 位查询码」，请核对后重试",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                confirmBtn.setEnabled(false);
                confirmBtn.setText("验证中…");
                codeInput.setEnabled(false);

                Thread t = new Thread(() -> {
                    FeedbackUploader.StatusQueryResult res =
                            FeedbackUploader.fetchSingleTicketByRecovery(ticket);
                    activity.runOnUiThread(() -> {
                        if (activity.isFinishing() || activity.isDestroyed()) return;
                        if (!res.success()) {
                            confirmBtn.setEnabled(true);
                            confirmBtn.setText("验证并找回");
                            codeInput.setEnabled(true);
                            Toast.makeText(activity, res.message(), Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (res.items().isEmpty()) {
                            confirmBtn.setEnabled(true);
                            confirmBtn.setText("验证并找回");
                            codeInput.setEnabled(true);
                            Toast.makeText(activity,
                                    "单号不存在或查询码不匹配，请确认找回码是否正确",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        FeedbackUploader.RemoteTicketStatus remote = res.items().get(0);
                        List<FeedbackHistoryStore.Entry> updated = FeedbackHistoryStore.upsertRecovered(
                                FeedbackHistoryStore.load(activity), ticket.userToken(), remote);
                        FeedbackHistoryStore.save(activity, updated);
                        recoverDialog.dismiss();
                        Toast.makeText(activity,
                                "已恢复反馈单 " + remote.feedbackId(), Toast.LENGTH_SHORT).show();
                        if (onRecovered != null) onRecovered.run();
                    });
                }, "pcc-feedback-recover");
                t.setDaemon(true);
                t.start();
            });
        }
    }

    private static LinearLayout makeCard(Activity activity,
                                         ThemeStyles.Palette palette,
                                         boolean accentBorder) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10));
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
        int fill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(day, glass, palette.control());
        int stroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(
                day, glass, accentBorder, palette.accent(), palette.border());
        float density = activity.getResources().getDisplayMetrics().density;
        float strokePx = stroke == 0 ? 0f
                : (accentBorder ? Math.max(1.2f, density) : Math.max(1f, density * 0.65f));
        box.setBackground(new SquircleDrawable(fill, stroke, dp(activity, 14), strokePx));
        return box;
    }

    private static LinearLayout makeReplyCalloutCard(Activity activity,
                                                     ThemeStyles.Palette palette) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 10), dp(activity, 9));
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        int tintFill = day ? 0x14059669 : 0x2410B981;
        int stroke = (palette.accent() & 0x00FFFFFF) | (day ? 0x45000000 : 0x55000000);
        float density = activity.getResources().getDisplayMetrics().density;
        box.setBackground(new SquircleDrawable(
                tintFill, stroke, dp(activity, 11), Math.max(1f, density * 0.85f)));
        return box;
    }

    private static TextView makeBadgePill(Activity activity, String label, int bgColor) {
        TextView badge = new TextView(activity);
        badge.setText(label);
        badge.setTextSize(11f);
        badge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        badge.setTextColor(Color.WHITE);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(activity, 8), dp(activity, 3), dp(activity, 8), dp(activity, 3));
        badge.setBackground(new SquircleDrawable(bgColor, 0, dp(activity, 9), 0f));
        return badge;
    }

    private static Button makeFilledButton(Activity activity,
                                           String label,
                                           ThemeStyles.Palette palette) {
        Button btn = new Button(activity);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(13f);
        btn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        btn.setTextColor(Color.WHITE);
        btn.setMinHeight(dp(activity, 38));
        btn.setMinimumHeight(dp(activity, 38));
        btn.setStateListAnimator(null);
        btn.setPadding(dp(activity, 14), dp(activity, 6), dp(activity, 14), dp(activity, 6));
        btn.setBackground(new SquircleDrawable(palette.accent(), 0, dp(activity, 13), 0f));
        HandheldMotion.attachSpringPress(btn);
        return btn;
    }

    private static TextView makeActionLink(Activity activity, String label, int color) {
        TextView link = makeText(activity, label, 13f, color, true);
        link.setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 4), dp(activity, 8));
        return link;
    }

    private static TextView makeText(Activity activity, String value, float sizeSp, int color, boolean bold) {
        TextView tv = new TextView(activity);
        tv.setText(value);
        tv.setTextSize(sizeSp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return tv;
    }

    private static LinearLayout makeRow(Activity activity) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private static void addWithTopMargin(LinearLayout parent, View child, int topPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topPx;
        parent.addView(child, lp);
    }

    private static void copyToClipboard(Activity activity, String label, String text) {
        ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }

    private static int dp(Activity activity, float dp) {
        return Math.round(dp * activity.getResources().getDisplayMetrics().density);
    }
}
