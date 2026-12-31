package com.otrong.carcontrol.handheld;

import java.util.regex.Pattern;

/** Formats release Markdown for the phone and installer update dialogs. */
public final class ReleaseNotes {
    private static final int MAX_NOTES_CHARS = 4000;
    private static final Pattern HEADING = Pattern.compile("^#{1,6}\\s+");
    private static final Pattern LINK = Pattern.compile("\\[([^\\]]+)\\]\\(([^)]+)\\)");

    private ReleaseNotes() {}

    public static String format(String raw, boolean indentNestedBullets) {
        if (raw == null || raw.isEmpty()) return "";
        String text = raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (text.isEmpty()) return "";
        StringBuilder formatted = new StringBuilder(Math.min(text.length(), MAX_NOTES_CHARS));
        boolean blankLine = false;
        for (String rawLine : text.split("\n", -1)) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                if (formatted.length() > 0 && !blankLine) {
                    formatted.append('\n');
                    blankLine = true;
                }
                continue;
            }
            blankLine = false;
            line = HEADING.matcher(line).replaceFirst("");
            if (line.startsWith("- ") || line.startsWith("* ")) {
                boolean indented = indentNestedBullets && (rawLine.startsWith("  ") || rawLine.startsWith("\t"));
                line = (indented ? "  · " : "• ") + line.substring(2).trim();
            }
            line = LINK.matcher(line).replaceAll("$1")
                    .replace("**", "")
                    .replace("__", "")
                    .replace("`", "");
            if (formatted.length() > 0) formatted.append('\n');
            if (formatted.length() + line.length() > MAX_NOTES_CHARS) {
                int remaining = Math.max(0, MAX_NOTES_CHARS - formatted.length() - 1);
                if (remaining > 0) formatted.append(line, 0, Math.min(line.length(), remaining));
                formatted.append('…');
                break;
            }
            formatted.append(line);
        }
        return formatted.toString().trim();
    }
}
