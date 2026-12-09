package server;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Các thành phần dùng chung giữa các luồng xử lý client. */
final class ServerContext {
    final UserStore users;
    final AssignmentStore assignments;
    final SubmissionStore submissions;
    final int port;
    final boolean tls;
    /** Vân tay chứng chỉ TLS (null nếu không dùng TLS). */
    final String fingerprint;
    final Set<ClientHandler> sessions = ConcurrentHashMap.newKeySet();
    /** Giới hạn tốc độ nhận dữ liệu cho mỗi client (KB/s), 0 = không giới hạn. Đổi được khi đang chạy. */
    volatile int maxKbps;

    ServerContext(UserStore users, AssignmentStore assignments, SubmissionStore submissions,
                  int port, boolean tls, String fingerprint) {
        this.users = users;
        this.assignments = assignments;
        this.submissions = submissions;
        this.port = port;
        this.tls = tls;
        this.fingerprint = fingerprint;
    }
}
