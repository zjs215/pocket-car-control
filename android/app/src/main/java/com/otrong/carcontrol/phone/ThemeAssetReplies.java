package com.otrong.carcontrol.phone;

import android.content.Context;

import com.otrong.carcontrol.appearance.OnlineTheme;
import com.otrong.carcontrol.appearance.OnlineTheme.Asset;
import com.otrong.carcontrol.appearance.ThemeFiles;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Base64;
import java.util.EnumMap;

final class ThemeAssetReplies {
    private final Context context;
    private final OnlineThemes library;
    private OnlineTheme preparedTheme;
    private final EnumMap<Asset, Encoded> prepared = new EnumMap<>(Asset.class);

    private record Encoded(String data, String sha256, int length) {}

    record RawAsset(byte[] bytes, String sha256, boolean day) {}

    ThemeAssetReplies(Context context) {
        this.context = context;
        this.library = new OnlineThemes(context);
    }

    synchronized JSONObject reply(BandMessage message, OnlineTheme selected, boolean vela) throws JSONException {
        var request = message.themeAsset();
        Asset role = request.role();
        boolean supported = vela ? Asset.velaPair().contains(role) : Asset.watchPair().contains(role);
        if (!supported || selected == null || !selected.id().equals(request.id())
                || selected.version() != request.version()) {
            return BandMessage.themeAssetReply(message.id(), "", 0, request.index(), 0, "");
        }

        if (!selected.equals(preparedTheme)) {
            preparedTheme = selected;
            prepared.clear();
        }
        Encoded encoded = prepared.get(role);
        if (encoded == null) {
            encoded = load(selected, role);
            if (encoded == null) return BandMessage.themeAssetReply(message.id(), "", 0, request.index(), 0, "");
            prepared.put(role, encoded);
        }
        int width = CarImage.CHUNK_CHARS;
        int offset = request.index() * width;
        int total = (encoded.data().length() + width - 1) / width;
        if (offset >= encoded.data().length()) {
            return BandMessage.themeAssetReply(message.id(), "", 0, request.index(), 0, "");
        }
        String slice = encoded.data().substring(offset, Math.min(offset + width, encoded.data().length()));
        return BandMessage.themeAssetReply(message.id(), encoded.sha256(), encoded.length(), request.index(), total, slice);
    }

    synchronized RawAsset loadRawVelaAsset(BandMessage message, OnlineTheme selected) {
        if (message == null || message.themeAsset() == null || selected == null) return null;
        var request = message.themeAsset();
        Asset role = request.role();
        if (!Asset.velaPair().contains(role)
                || !selected.id().equals(request.id())
                || selected.version() != request.version()) {
            return null;
        }
        var entry = library.installed(selected);
        if (entry == null) return null;
        var expected = entry.assets().get(role);
        if (expected == null) return null;
        try {
            byte[] data = Files.readAllBytes(ThemeFiles.asset(context, selected, role).toPath());
            if (data.length != expected.bytes() || !ThemeFiles.sha256(data).equals(expected.sha256())) {
                return null;
            }
            return new RawAsset(data, expected.sha256(), role == Asset.VELA_DAY);
        } catch (IOException ignored) {
            return null;
        }
    }

    private Encoded load(OnlineTheme theme, Asset role) {
        var entry = library.installed(theme);
        if (entry == null) return null;
        var expected = entry.assets().get(role);
        try {
            byte[] data = Files.readAllBytes(ThemeFiles.asset(context, theme, role).toPath());
            if (data.length != expected.bytes() || !ThemeFiles.sha256(data).equals(expected.sha256())) return null;
            return new Encoded(Base64.getEncoder().encodeToString(data), expected.sha256(), data.length);
        } catch (IOException ignored) {
            return null;
        }
    }
}
