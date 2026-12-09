package common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

public final class HashUtil {
    private HashUtil() {}

    public static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String toHex(byte[] bytes) {
        return HexFormat.of().formatHex(bytes);
    }

    public static boolean isSha256Hex(String s) {
        return s != null && s.matches("[0-9a-fA-F]{64}");
    }

    /** Mật khẩu được lưu dạng SHA-256(mssv + ":" + matKhau), không lưu bản rõ. */
    public static String hashPassword(String studentId, String password) {
        return toHex(sha256().digest((studentId + ":" + password).getBytes(StandardCharsets.UTF_8)));
    }

    /** Vân tay chứng chỉ: SHA-256 của chứng chỉ (dạng DER), viết kiểu AB:CD:EF:... */
    public static String fingerprint(byte[] encodedCertificate) {
        return HexFormat.ofDelimiter(":").withUpperCase()
                .formatHex(sha256().digest(encodedCertificate)).toUpperCase(Locale.ROOT);
    }
}
