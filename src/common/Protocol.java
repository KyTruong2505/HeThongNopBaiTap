package common;

/**
 * Giao thức trao đổi giữa client và server (TCP, có thể bọc TLS; dùng DataInput/DataOutputStream).
 *
 * Mỗi yêu cầu bắt đầu bằng một chuỗi lệnh (writeUTF), theo sau là các tham số.
 * Mỗi phản hồi bắt đầu bằng OK / ERR / READY.
 *
 *  LOGIN           : C→S  UTF mssv, UTF matKhau
 *                    S→C  OK, UTF hoTen                     | ERR, UTF lyDo
 *  LIST            : C→S  (không tham số)
 *                    S→C  OK, long gioServer, int n, n × (AssignmentInfo, int soLanDaNop)
 *  SUBMIT          : C→S  UTF maBai, UTF tenTep, long kichThuoc, UTF sha256
 *                    S→C  READY, long offset                | ERR, UTF lyDo   (từ chối trước khi gửi dữ liệu)
 *                    C→S  (kichThuoc - offset) byte nội dung, bắt đầu từ vị trí offset
 *                    S→C  OK, SubmissionRecord (biên nhận)  | ERR, UTF lyDo
 *                    offset > 0 nghĩa là server đã giữ sẵn phần đầu tệp từ lần gửi bị gián đoạn trước.
 *  HISTORY         : C→S  (không tham số)
 *                    S→C  OK, int n, n × SubmissionRecord
 *  CHANGE_PASSWORD : C→S  UTF matKhauCu, UTF matKhauMoi
 *                    S→C  OK                                | ERR, UTF lyDo
 *  LOGOUT          : C→S  (không tham số)
 *                    S→C  OK  rồi đóng kết nối
 *
 * Tìm server (UDP broadcast tới DISCOVERY_PORT):
 *   C→S  "NOPBAI_DISCOVER"
 *   S→C  "NOPBAI_SERVER|<cổng TCP>|<tên máy>|<1 nếu dùng TLS, 0 nếu không>"
 */
public final class Protocol {
    private Protocol() {}

    public static final int DEFAULT_PORT = 6789;
    public static final int DISCOVERY_PORT = 5001;
    public static final String DISCOVERY_REQUEST = "NOPBAI_DISCOVER";
    public static final String DISCOVERY_RESPONSE = "NOPBAI_SERVER";

    public static final String LOGIN = "LOGIN";
    public static final String LIST = "LIST";
    public static final String SUBMIT = "SUBMIT";
    public static final String HISTORY = "HISTORY";
    public static final String CHANGE_PASSWORD = "CHANGE_PASSWORD";
    public static final String LOGOUT = "LOGOUT";

    public static final String OK = "OK";
    public static final String ERR = "ERR";
    public static final String READY = "READY";

    public static final int BUFFER_SIZE = 64 * 1024;
    public static final int MAX_FILENAME_LENGTH = 255;
    public static final int MIN_PASSWORD_LENGTH = 6;
}
