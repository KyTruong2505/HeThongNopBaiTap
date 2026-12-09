package server;

import common.AssignmentInfo;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Danh sách bài tập, lưu trong data/assignments.txt. Mỗi dòng:
 *   mã|tên bài|hạn nộp (yyyy-MM-dd HH:mm)|định dạng (pdf,docx,...)|dung lượng tối đa (MB)|mô tả
 */
final class AssignmentStore {
    static final DateTimeFormatter DEADLINE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static final String HEADER = """
            # Danh sách bài tập:  mã|tên bài|hạn nộp (yyyy-MM-dd HH:mm)|định dạng cho phép|dung lượng tối đa (MB)|mô tả
            # Quản lý trên giao diện server, hoặc sửa tệp này rồi gõ "reload" trên console server.
            """;

    private final Path file;
    private volatile Map<String, AssignmentInfo> assignments = Map.of();

    AssignmentStore(Path file) throws IOException {
        this.file = file;
        reload();
    }

    synchronized void reload() throws IOException {
        Map<String, AssignmentInfo> map = new TreeMap<>();
        int lineNo = 0;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            lineNo++;
            line = line.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] p = line.split("\\|", 6);
            try {
                if (p.length < 5) throw new IllegalArgumentException("thiếu trường");
                AssignmentInfo a = create(p[0], p[1], p[2], p[3], p[4], p.length > 5 ? p[5] : "");
                map.put(a.id(), a);
            } catch (IllegalArgumentException e) {
                Log.warn(file.getFileName() + " dòng " + lineNo + " sai định dạng (" + e.getMessage() + "), bỏ qua");
            }
        }
        assignments = Collections.unmodifiableMap(map);
    }

    /** Tạo và kiểm tra một bài tập từ dữ liệu dạng chuỗi (dùng khi đọc tệp và khi nhập trên giao diện). */
    static AssignmentInfo create(String id, String title, String deadline, String exts, String maxMB, String desc) {
        id = id.strip();
        title = title.strip();
        if (!id.matches("[A-Za-z0-9_-]{1,32}"))
            throw new IllegalArgumentException("Mã bài chỉ gồm chữ không dấu, số, '_', '-' (tối đa 32 ký tự)");
        if (title.isEmpty() || title.contains("|")) throw new IllegalArgumentException("Tên bài không được trống và không chứa '|'");
        long deadlineMs;
        try {
            deadlineMs = LocalDateTime.parse(deadline.strip(), DEADLINE_FMT)
                    .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Hạn nộp phải có dạng yyyy-MM-dd HH:mm, ví dụ 2026-12-31 23:59");
        }
        List<String> extList = Arrays.stream(exts.split(","))
                .map(s -> s.strip().toLowerCase(Locale.ROOT).replaceFirst("^\\.", ""))
                .filter(s -> !s.isEmpty()).distinct().toList();
        if (extList.isEmpty() || extList.stream().anyMatch(e -> !e.matches("[a-z0-9]{1,10}")))
            throw new IllegalArgumentException("Định dạng phải là danh sách phần mở rộng cách nhau dấu phẩy, ví dụ: pdf,docx");
        long maxBytes;
        try {
            maxBytes = (long) (Double.parseDouble(maxMB.strip().replace(',', '.')) * 1024 * 1024);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Dung lượng tối đa phải là số (MB)");
        }
        if (maxBytes <= 0 || maxBytes > 4L * 1024 * 1024 * 1024)
            throw new IllegalArgumentException("Dung lượng tối đa phải trong khoảng (0, 4096] MB");
        String description = desc == null ? "" : desc.strip().replaceAll("\\s*\\R\\s*", " ");
        return new AssignmentInfo(id, title, description, deadlineMs, extList, maxBytes);
    }

    AssignmentInfo get(String id) {
        return assignments.get(id);
    }

    List<AssignmentInfo> all() {
        return new ArrayList<>(assignments.values());
    }

    synchronized void upsert(AssignmentInfo a) throws IOException {
        Map<String, AssignmentInfo> m = new TreeMap<>(assignments);
        m.put(a.id(), a);
        save(m);
    }

    synchronized void delete(String id) throws IOException {
        Map<String, AssignmentInfo> m = new TreeMap<>(assignments);
        if (m.remove(id) != null) save(m);
    }

    private void save(Map<String, AssignmentInfo> m) throws IOException {
        StringBuilder sb = new StringBuilder(HEADER);
        for (AssignmentInfo a : m.values()) {
            sb.append(String.join("|", a.id(), a.title(), formatDeadline(a.deadline()),
                    String.join(",", a.extensions()), formatMB(a.maxBytes()), a.description())).append('\n');
        }
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, sb, StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        assignments = Collections.unmodifiableMap(m);
    }

    static String formatDeadline(long millis) {
        return DEADLINE_FMT.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()));
    }

    static String formatMB(long bytes) {
        return BigDecimal.valueOf(bytes).divide(BigDecimal.valueOf(1024 * 1024), 3, RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
    }
}
