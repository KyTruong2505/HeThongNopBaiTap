package server;

import common.AssignmentInfo;
import common.HashUtil;
import common.SubmissionRecord;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.text.Normalizer;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Lưu bài nộp theo cấu trúc:  submissions/<mã bài>/<mssv>/v<lần>_<thời gian>_<tên tệp>
 * và ghi nhật ký vào submissions/submissions.log (một dòng / lần nộp).
 * Mỗi lần nộp lại được lưu thành phiên bản mới, không ghi đè bài cũ.
 *
 * Tệp đang tải dở được giữ trong submissions/.tmp/ (tối đa 24 giờ) để client nộp tiếp khi mất kết nối.
 */
final class SubmissionStore {
    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
            .withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter RECEIPT_TS = DateTimeFormatter.ofPattern("yyMMddHHmmss")
            .withZone(ZoneId.systemDefault());
    static final long PARTIAL_TTL_MS = 24L * 60 * 60 * 1000;

    /** Tệp tải dở của một (sinh viên, bài tập, nội dung tệp). */
    record PartialUpload(String key, Path data, Path meta) {}

    private final Path root;
    private final Path tempDir;
    private final Path logFile;
    private final List<SubmissionRecord> records = new ArrayList<>();
    private final Set<String> activeUploads = ConcurrentHashMap.newKeySet();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    SubmissionStore(Path root) throws IOException {
        this.root = root.toAbsolutePath().normalize();
        this.tempDir = this.root.resolve(".tmp");
        this.logFile = this.root.resolve("submissions.log");
        Files.createDirectories(tempDir);
        cleanTemp();
        if (Files.exists(logFile)) {
            for (String line : Files.readAllLines(logFile, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                try {
                    records.add(SubmissionRecord.fromLogLine(line));
                } catch (RuntimeException e) {
                    Log.warn(e.getMessage());
                }
            }
        }
    }

    /** Xóa tệp tải dở quá 24 giờ. */
    private void cleanTemp() throws IOException {
        long now = System.currentTimeMillis();
        try (var s = Files.list(tempDir)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                if (now - Files.getLastModifiedTime(p).toMillis() > PARTIAL_TTL_MS) Files.deleteIfExists(p);
            }
        }
    }

    Path root() {
        return root;
    }

    void addListener(Runnable r) {
        listeners.add(r);
    }

    // ===================== Tải lên dở dang (nộp tiếp) =====================

    PartialUpload partial(String studentId, String assignmentId, String sha256) {
        String key = HashUtil.toHex(HashUtil.sha256().digest(
                (studentId + "|" + assignmentId + "|" + sha256).getBytes(StandardCharsets.UTF_8))).substring(0, 32);
        return new PartialUpload(key, tempDir.resolve(key + ".part"), tempDir.resolve(key + ".meta"));
    }

    /** Không cho hai kết nối cùng ghi vào một tệp tải dở. */
    boolean tryLock(PartialUpload p) {
        return activeUploads.add(p.key());
    }

    void unlock(PartialUpload p) {
        activeUploads.remove(p.key());
    }

    /** Thời điểm bắt đầu nộp lần đầu (dùng để xét hạn nộp khi nộp tiếp), hoặc -1 nếu chưa có. */
    long readStartTime(PartialUpload p) {
        try {
            return Long.parseLong(Files.readString(p.meta()).strip());
        } catch (IOException | NumberFormatException e) {
            return -1;
        }
    }

    void writeStartTime(PartialUpload p, long time) throws IOException {
        Files.writeString(p.meta(), Long.toString(time));
    }

    void discard(PartialUpload p) throws IOException {
        Files.deleteIfExists(p.data());
        Files.deleteIfExists(p.meta());
    }

    // ===================== Lưu bài =====================

    /** Chuyển tệp đã nhận đủ vào thư mục của sinh viên và ghi nhật ký. */
    SubmissionRecord save(String studentId, AssignmentInfo a, String safeName,
                          Path dataFile, long size, String sha256, long time) throws IOException {
        SubmissionRecord rec;
        synchronized (this) {
            int version = countFor(studentId, a.id()) + 1;
            Instant t = Instant.ofEpochMilli(time);
            Path dir = root.resolve(a.id()).resolve(studentId);
            Files.createDirectories(dir);
            Path target = dir.resolve("v" + version + "_" + FILE_TS.format(t) + "_" + safeName);
            if (!target.normalize().startsWith(root)) throw new IOException("Đường dẫn lưu không hợp lệ");
            try {
                Files.move(dataFile, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(dataFile, target, StandardCopyOption.REPLACE_EXISTING);
            }
            // (mssv, mã bài, lần nộp) là duy nhất nên mã biên nhận không bao giờ trùng
            String receiptHash = HashUtil.toHex(HashUtil.sha256().digest(
                    (studentId + "|" + a.id() + "|" + version + "|" + sha256).getBytes(StandardCharsets.UTF_8)));
            String receipt = "NB" + RECEIPT_TS.format(t) + "-" + receiptHash.substring(0, 6).toUpperCase(Locale.ROOT);
            String relPath = root.relativize(target).toString().replace('\\', '/');
            rec = new SubmissionRecord(receipt, studentId, a.id(), safeName, relPath, size, sha256, time, version);
            try (BufferedWriter w = Files.newBufferedWriter(logFile, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                w.write(rec.toLogLine());
                w.newLine();
            }
            records.add(rec);
        }
        for (Runnable r : listeners) r.run();
        return rec;
    }

    // ===================== Truy vấn =====================

    synchronized int countFor(String studentId, String assignmentId) {
        return (int) records.stream()
                .filter(r -> r.studentId().equals(studentId) && r.assignmentId().equals(assignmentId))
                .count();
    }

    synchronized int countForStudent(String studentId) {
        return (int) records.stream().filter(r -> r.studentId().equals(studentId)).count();
    }

    synchronized Optional<SubmissionRecord> latestFor(String studentId, String assignmentId) {
        return records.stream()
                .filter(r -> r.studentId().equals(studentId) && r.assignmentId().equals(assignmentId))
                .max(Comparator.comparingInt(SubmissionRecord::version));
    }

    synchronized List<SubmissionRecord> historyOf(String studentId) {
        return records.stream()
                .filter(r -> r.studentId().equals(studentId))
                .sorted(Comparator.comparingLong(SubmissionRecord::time).reversed()
                        .thenComparing(Comparator.comparingInt(SubmissionRecord::version).reversed()))
                .toList();
    }

    /** Các sinh viên (khác nhau) đã nộp bài này. */
    synchronized Set<String> studentsOf(String assignmentId) {
        Set<String> s = new LinkedHashSet<>();
        for (SubmissionRecord r : records) if (r.assignmentId().equals(assignmentId)) s.add(r.studentId());
        return s;
    }

    synchronized int total() {
        return records.size();
    }

    /** Đường dẫn tuyệt đối của tệp đã lưu (chỉ trong thư mục lưu trữ). */
    Path resolve(String storedPath) {
        Path p = root.resolve(storedPath).normalize();
        if (!p.startsWith(root)) throw new IllegalArgumentException("Đường dẫn không hợp lệ");
        return p;
    }

    /**
     * Làm sạch tên tệp do client gửi lên: bỏ đường dẫn, ký tự điều khiển và ký tự đặc biệt
     * (chống path traversal kiểu "../../etc/passwd").
     * @return tên an toàn, hoặc null nếu không hợp lệ.
     */
    static String sanitizeFileName(String name) {
        if (name == null) return null;
        name = Normalizer.normalize(name, Normalizer.Form.NFC);
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        name = name.substring(slash + 1);
        name = name.replaceAll("[^\\p{L}\\p{M}\\p{N}._\\-() \\[\\]]", "_").strip();
        name = name.replaceFirst("^\\.+", "");           // không cho tệp ẩn / ".."
        if (name.isEmpty()) return null;
        if (name.length() > 120) {                         // rút gọn nhưng giữ phần mở rộng
            int dot = name.lastIndexOf('.');
            String ext = (dot > 0 && name.length() - dot <= 10) ? name.substring(dot) : "";
            name = name.substring(0, 120 - ext.length()) + ext;
        }
        return name;
    }
}
