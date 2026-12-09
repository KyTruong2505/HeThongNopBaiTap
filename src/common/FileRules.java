package common;

import java.util.Locale;
import java.util.Set;

/** Quy tắc kiểm tra định dạng tệp: phần mở rộng + chữ ký (magic bytes) của nội dung. */
public final class FileRules {
    private FileRules() {}

    /** Số byte đầu tệp server giữ lại để kiểm tra chữ ký nội dung. */
    public static final int HEADER_BYTES = 8192;

    private static final Set<String> ZIP_BASED = Set.of("zip", "docx", "xlsx", "pptx", "jar", "odt", "ods", "odp");
    private static final Set<String> OLE_BASED = Set.of("doc", "xls", "ppt");
    private static final Set<String> TEXT_BASED = Set.of("txt", "java", "c", "cpp", "h", "hpp", "cs", "py",
            "js", "ts", "html", "css", "md", "sql", "csv", "json", "xml");

    public static String extensionOf(String fileName) {
        int i = fileName.lastIndexOf('.');
        if (i < 0 || i == fileName.length() - 1) return "";
        return fileName.substring(i + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * Kiểm tra nội dung tệp có khớp với phần mở rộng không (chống đổi tên .exe thành .pdf...).
     * @return null nếu hợp lệ, ngược lại là lý do từ chối.
     */
    public static String checkContent(String ext, byte[] head, int len) {
        boolean ok;
        String expected;
        if (ext.equals("pdf")) {
            ok = startsWith(head, len, 0x25, 0x50, 0x44, 0x46);               // %PDF
            expected = "PDF";
        } else if (ZIP_BASED.contains(ext)) {
            ok = startsWith(head, len, 0x50, 0x4B, 0x03, 0x04)                 // PK..
                    || startsWith(head, len, 0x50, 0x4B, 0x05, 0x06);
            expected = "ZIP/Office Open XML";
        } else if (OLE_BASED.contains(ext)) {
            ok = startsWith(head, len, 0xD0, 0xCF, 0x11, 0xE0);
            expected = "Microsoft Office 97-2003";
        } else if (ext.equals("rar")) {
            ok = startsWith(head, len, 0x52, 0x61, 0x72, 0x21);               // Rar!
            expected = "RAR";
        } else if (ext.equals("7z")) {
            ok = startsWith(head, len, 0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C);
            expected = "7-Zip";
        } else if (ext.equals("png")) {
            ok = startsWith(head, len, 0x89, 0x50, 0x4E, 0x47);
            expected = "PNG";
        } else if (ext.equals("jpg") || ext.equals("jpeg")) {
            ok = startsWith(head, len, 0xFF, 0xD8, 0xFF);
            expected = "JPEG";
        } else if (TEXT_BASED.contains(ext)) {
            ok = true;
            for (int i = 0; i < len; i++) {
                if (head[i] == 0) { ok = false; break; }                        // tệp nhị phân
            }
            expected = "văn bản thuần";
        } else {
            return null; // định dạng khác: chỉ kiểm tra phần mở rộng
        }
        return ok ? null : "Nội dung tệp không đúng định dạng ." + ext + " (không phải tệp " + expected + ")";
    }

    private static boolean startsWith(byte[] head, int len, int... sig) {
        if (len < sig.length) return false;
        for (int i = 0; i < sig.length; i++) {
            if ((head[i] & 0xFF) != sig[i]) return false;
        }
        return true;
    }

    public static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format("%.2f MB", bytes / (1024.0 * 1024));
        return String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }
}
