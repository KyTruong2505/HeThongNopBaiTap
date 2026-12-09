package client;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import java.util.prefs.Preferences;

/**
 * Ghim chứng chỉ server theo kiểu "tin ở lần đầu" (giống SSH):
 *  - Lần đầu kết nối tới một server: hiện vân tay để sinh viên so với màn hình của giảng viên, rồi lưu lại.
 *  - Những lần sau: vân tay phải khớp với bản đã lưu. Nếu khác → cảnh báo giả mạo server (man-in-the-middle).
 */
public final class CertificatePins implements ServerConnection.FingerprintVerifier {
    private final Preferences prefs = Preferences.userNodeForPackage(CertificatePins.class).node("pins");

    @Override
    public boolean verify(String server, String fingerprint) {
        String known = prefs.get(server, null);
        if (fingerprint.equals(known)) return true;

        String fp = fingerprint.substring(0, 47) + "\n" + fingerprint.substring(48);
        String message;
        int type;
        if (known == null) {
            message = "Lần đầu kết nối tới server " + server + ".\n\n"
                    + "Vân tay chứng chỉ (SHA-256):\n" + fp + "\n\n"
                    + "Hãy so sánh với \"Vân tay TLS\" hiển thị trên màn hình server của giảng viên.\n"
                    + "Tin cậy server này?";
            type = JOptionPane.QUESTION_MESSAGE;
        } else {
            message = "CẢNH BÁO: Chứng chỉ của server " + server + " đã THAY ĐỔI!\n\n"
                    + "Có thể có máy khác đang giả mạo server để lấy mật khẩu và bài làm (tấn công man-in-the-middle).\n\n"
                    + "Vân tay mới:\n" + fp + "\n\n"
                    + "Chỉ chấp nhận nếu giảng viên xác nhận vừa tạo lại chứng chỉ. Tiếp tục?";
            type = JOptionPane.WARNING_MESSAGE;
        }

        boolean[] accepted = {false};
        Runnable ask = () -> accepted[0] = JOptionPane.showConfirmDialog(null, message, "Xác minh server",
                JOptionPane.YES_NO_OPTION, type) == JOptionPane.YES_OPTION;
        try {
            if (SwingUtilities.isEventDispatchThread()) ask.run();
            else SwingUtilities.invokeAndWait(ask);
        } catch (Exception e) {
            return false;
        }
        if (accepted[0]) prefs.put(server, fingerprint);
        return accepted[0];
    }
}
