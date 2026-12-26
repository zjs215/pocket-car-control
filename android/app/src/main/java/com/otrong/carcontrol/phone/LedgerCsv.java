package com.otrong.carcontrol.phone;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PushbackReader;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class LedgerCsv {
    private static final String[] HEADER = {"账本格式", "记录编号", "日期时间", "分类", "实付金额", "加油量 (L)",
            "充电量 (kWh)", "仪表里程 (km)", "优惠立减", "备注", "已加满", "亮红灯", "座驾编号"};
    private static final DateTimeFormatter TIME = new DateTimeFormatterBuilder()
            .appendPattern("uuuu-M-d H:mm[:ss]").toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter OUTPUT_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT);
    private static final int MAX_ROWS = 50_000;
    private static final int MAX_CHARACTERS = 12_000_000;
    private static final int MAX_ROW_CHARACTERS = 32_768;

    record Issue(int line, String reason) {}
    record Preview(List<LedgerEntry> entries, int duplicates, List<Issue> issues) {}
    private record Row(int line, List<String> fields) {}

    private LedgerCsv() {}

    static void write(OutputStream stream, List<LedgerEntry> entries) throws IOException {
        BufferedWriter out = new BufferedWriter(new OutputStreamWriter(stream, StandardCharsets.UTF_8));
        out.write('\ufeff');
        out.write(encode(Arrays.asList(HEADER)));
        for (LedgerEntry entry : entries) {
            out.write(encode(fields(entry, escapeNote(entry.note()))));
        }
        out.flush();
    }

    static Preview preview(InputStream stream, Set<UUID> existing) throws IOException {
        var decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        Rows rows = new Rows(new PushbackReader(new BufferedReader(new InputStreamReader(stream, decoder))));
        Row header = rows.next();
        if (header == null) throw new IOException("CSV 文件为空");
        Columns columns = new Columns(header.fields());
        List<LedgerEntry> entries = new ArrayList<>();
        Set<UUID> seen = new HashSet<>(existing);
        Map<String, Integer> occurrences = new HashMap<>();
        Map<UUID, LedgerEntry> explicitRows = new HashMap<>();
        List<Issue> issues = new ArrayList<>();
        int duplicates = 0;
        int count = 0;
        Row row;
        while ((row = rows.next()) != null) {
            if (++count > MAX_ROWS) throw new IOException("CSV 超过 " + MAX_ROWS + " 行");
            if (row.fields().size() == 1 && row.fields().get(0).trim().isEmpty()) continue;
            try {
                if (row.fields().size() != header.fields().size()) throw new IllegalArgumentException("列数与表头不一致");
                LedgerEntry entry = columns.entry(row.fields());
                if (entry.id() == null) {
                    // Keep deterministic IDs of legacy imports stable after adding the optional column.
                    List<String> values = fields(entry, entry.note());
                    String canonical = encode(entry.vehicleId().isEmpty() ? values.subList(0, 12) : values);
                    int occurrence = occurrences.merge(canonical, 1, Integer::sum);
                    entry = entry.withId(UUID.nameUUIDFromBytes((canonical + occurrence).getBytes(StandardCharsets.UTF_8)));
                } else {
                    LedgerEntry previous = explicitRows.putIfAbsent(entry.id(), entry);
                    if (previous != null && !previous.equals(entry)) throw new IllegalArgumentException("同一记录编号有不同内容");
                }
                if (seen.add(entry.id())) entries.add(entry);
                else duplicates++;
            } catch (IllegalArgumentException invalid) {
                issues.add(new Issue(row.line(), invalid.getMessage()));
            }
        }
        return new Preview(entries, duplicates, issues);
    }

    private static List<String> fields(LedgerEntry entry, String note) {
        return Arrays.asList("1", entry.id() == null ? "" : entry.id().toString(), OUTPUT_TIME.format(entry.when()),
                entry.category().label, LedgerEntry.amount(entry.cents()),
                entry.category() == LedgerEntry.Category.FUEL ? LedgerEntry.decimal(entry.quantity()) : "",
                entry.category() == LedgerEntry.Category.CHARGE ? LedgerEntry.decimal(entry.quantity()) : "",
                LedgerEntry.decimal(entry.odometer()), entry.discountCents() == null ? "" : LedgerEntry.amount(entry.discountCents()),
                note, entry.category() == LedgerEntry.Category.FUEL ? (entry.fullTank() ? "是" : "否") : "",
                entry.category() == LedgerEntry.Category.FUEL ? (entry.lowFuel() ? "是" : "否") : "", entry.vehicleId());
    }

    private static String encode(List<String> values) {
        StringBuilder text = new StringBuilder();
        for (String value : values) {
            if (text.length() > 0) text.append(',');
            text.append('"').append(value.replace("\"", "\"\"")).append('"');
        }
        return text.append("\r\n").toString();
    }

    // Keep spreadsheet formula-like notes literal while preserving the original note on import.
    private static String escapeNote(String note) {
        String trimmed = note.trim();
        boolean formula = !trimmed.isEmpty() && "=+-@".indexOf(trimmed.charAt(0)) >= 0;
        return formula || note.startsWith("'") || note.startsWith("\t") || note.startsWith("\r") || note.startsWith("\n")
                ? "'" + note : note;
    }

    private static LocalDateTime parseTime(String text) {
        try {
            return LocalDateTime.parse(text.trim().replace('/', '-').replace('T', ' '), TIME);
        } catch (DateTimeParseException error) {
            throw new IllegalArgumentException("日期时间需为 年-月-日 时:分");
        }
    }

    private static boolean flag(String text, String label) {
        return switch (text.trim().toLowerCase(Locale.ROOT)) {
            case "", "否", "0", "false", "no" -> false;
            case "是", "1", "true", "yes", "已加满", "亮红灯" -> true;
            default -> throw new IllegalArgumentException(label + "需填写是或否");
        };
    }

    private static final class Columns {
        private final int format, id, when, category, cents, fuel, charge, quantity, odometer, discount, note, full, low, vehicle;

        Columns(List<String> fields) throws IOException {
            Map<String, Integer> positions = new HashMap<>();
            for (int index = 0; index < fields.size(); index++) {
                positions.putIfAbsent(normalize(fields.get(index)), index);
            }
            format = column(positions, HEADER[0]);
            id = column(positions, HEADER[1]);
            when = column(positions, HEADER[2], "记账时间", "消费时间");
            category = column(positions, HEADER[3], "类别", "类型", "费用类型", "消费类型");
            cents = column(positions, HEADER[4], "实付金额 (¥)", "实付金额 (元)", "实付", "金额 (元)", "金额");
            fuel = column(positions, HEADER[5], "加油升数 (L)", "加油升数", "加油量", "升数");
            charge = column(positions, HEADER[6], "充电量", "度数");
            quantity = column(positions, "能量", "数量");
            odometer = column(positions, HEADER[7], "仪表里程", "里程 (km)", "加油里程 (km)", "里程");
            discount = column(positions, HEADER[8], "优惠金额 (元)", "优惠金额", "优惠");
            note = column(positions, HEADER[9]);
            full = column(positions, HEADER[10], "是否加满");
            low = column(positions, HEADER[11], "是否亮红灯");
            vehicle = column(positions, HEADER[12]);
            if (when < 0 || cents < 0) throw new IOException("CSV 表头需要包含「日期时间」和「实付金额」");
        }

        LedgerEntry entry(List<String> row) {
            String version = get(row, format).trim();
            if (format >= 0 && !"1".equals(version)) throw new IllegalArgumentException("账本格式版本不受支持");
            String key = get(row, id).trim();
            UUID uuid = null;
            if (!key.isEmpty()) {
                try {
                    uuid = UUID.fromString(key);
                    if (!uuid.toString().equalsIgnoreCase(key)) throw new IllegalArgumentException();
                } catch (IllegalArgumentException error) {
                    throw new IllegalArgumentException("记录编号无效");
                }
            }
            String fuelValue = get(row, fuel).trim();
            String chargeValue = get(row, charge).trim();
            String kind = get(row, category).trim();
            LedgerEntry.Category type = kind.isEmpty() ? defaultCategory(fuelValue, chargeValue) : LedgerEntry.Category.fromLabel(kind);
            String energy = !fuelValue.isEmpty() ? fuelValue : chargeValue;
            if (energy.isEmpty() && type.hasQuantity()) energy = get(row, quantity).trim();
            if (type == LedgerEntry.Category.FUEL && !chargeValue.isEmpty()
                    || type == LedgerEntry.Category.CHARGE && !fuelValue.isEmpty()) {
                throw new IllegalArgumentException("分类与加油量或充电量不一致");
            }
            String memo = get(row, note);
            if (format >= 0 && memo.startsWith("'")) memo = memo.substring(1);
            return new LedgerEntry(uuid, parseTime(get(row, when)), type, LedgerEntry.parseCents(get(row, cents), "实付金额"),
                    LedgerEntry.optionalDecimal(energy, "加油量或充电量"),
                    LedgerEntry.optionalDecimal(get(row, odometer), "仪表里程"),
                    LedgerEntry.optionalCents(get(row, discount), "优惠金额"), memo,
                    flag(get(row, full), "已加满"), flag(get(row, low), "亮红灯"), get(row, vehicle));
        }

        private static LedgerEntry.Category defaultCategory(String fuelValue, String chargeValue) {
            if (!fuelValue.isEmpty()) return LedgerEntry.Category.FUEL;
            if (!chargeValue.isEmpty()) return LedgerEntry.Category.CHARGE;
            return LedgerEntry.Category.OTHER;
        }

        private static String normalize(String name) {
            return name.replace("\ufeff", "").replace(" ", "").replace('（','(').replace('）',')')
                    .replace('￥','¥').trim().toLowerCase(Locale.ROOT);
        }

        private static int column(Map<String, Integer> positions, String... names) {
            for (String name : names) {
                Integer position = positions.get(normalize(name));
                if (position != null) return position;
            }
            return -1;
        }

        private static String get(List<String> row, int position) { return position < 0 ? "" : row.get(position); }
    }

    private static final class Rows {
        private final PushbackReader reader;
        private int line = 1;
        private int characters;

        Rows(PushbackReader reader) { this.reader = reader; }

        Row next() throws IOException {
            List<String> fields = new ArrayList<>();
            StringBuilder field = new StringBuilder();
            int startLine = line;
            int length = 0;
            boolean quoted = false;
            boolean closedQuote = false;
            int character;
            while ((character = read()) != -1) {
                if (characters == 1 && character == '\ufeff') continue;
                if (++length > MAX_ROW_CHARACTERS) throw corrupt(startLine, "单行过长");
                if (character == '\r') {
                    int afterCr = read();
                    if (afterCr != '\n' && afterCr != -1) unread(afterCr);
                    character = '\n';
                    if (quoted) {
                        field.append('\r');
                        if (afterCr == '\n') field.append('\n');
                        line++;
                        continue;
                    }
                }
                if (quoted) {
                    if (character == '"') {
                        int afterQuote = read();
                        if (afterQuote == '"') field.append('"');
                        else {
                            if (afterQuote != -1) unread(afterQuote);
                            quoted = false;
                            closedQuote = true;
                        }
                    } else {
                        if (character == '\n') line++;
                        field.append((char) character);
                    }
                } else if (character == '\n') {
                    line++;
                    fields.add(field.toString());
                    return new Row(startLine, fields);
                } else if (character == ',') {
                    fields.add(field.toString());
                    field.setLength(0);
                    closedQuote = false;
                } else if (closedQuote || character == '"' && field.length() != 0) {
                    throw corrupt(startLine, "引号格式错误");
                } else if (character == '"') {
                    quoted = true;
                } else field.append((char) character);
            }
            if (quoted) throw corrupt(startLine, "引号未闭合");
            if (length == 0) return null;
            fields.add(field.toString());
            return new Row(startLine, fields);
        }

        private int read() throws IOException {
            int value = reader.read();
            if (value >= 0 && ++characters > MAX_CHARACTERS) throw new IOException("CSV 文件过大");
            return value;
        }

        private void unread(int value) throws IOException {
            reader.unread(value);
            characters--;
        }

        private static IOException corrupt(int row, String reason) { return new IOException("第 " + row + " 行" + reason); }
    }
}
