package server;

import common.AssignmentInfo;
import common.FileRules;
import common.HashUtil;
import common.Protocol;
import common.SubmissionRecord;

import javax.net.ssl.SSLException;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;

/** Xử lý một kết nối của sinh viên (mỗi client một luồng). */
final class ClientHandler implements Runnable {
    private static final int IDLE_TIMEOUT_MS = 15 * 60 * 1000;
    private static final int MAX_LOGIN_FAILS = 5;

    private final Socket socket;
    private final ServerContext ctx;
    private final String remote;
    private DataInputStream in;
    private DataOutputStream out;
    private volatile UserStore.User user;
    private int loginFails;

    ClientHandler(Socket socket, ServerContext ctx) {
        this.socket = socket;
        this.ctx = ctx;
        this.remote = socket.getInetAddress().getHostAddress() + ":" + socket.getPort();
    }

    String describe() {
        UserStore.User u = user;
        return (u == null ? "(chưa đăng nhập)" : u.id() + " - " + u.fullName()) + " @ " + remote;
    }

    @Override
    public void run() {
        ctx.sessions.add(this);
        Log.info("Kết nối mới từ " + remote + (ctx.tls ? " (TLS)" : ""));
        try (socket) {
            socket.setSoTimeout(IDLE_TIMEOUT_MS);
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), Protocol.BUFFER_SIZE));
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), Protocol.BUFFER_SIZE));
            boolean running = true;
            while (running) {
                String cmd;
                try {
                    cmd = in.readUTF();
                } catch (EOFException e) {
                    break;
                }
                running = switch (cmd) {
                    case Protocol.LOGIN -> handleLogin();
                    case Protocol.LIST -> !requireLogin() || handleList();
                    case Protocol.SUBMIT -> handleSubmit();
                    case Protocol.HISTORY -> !requireLogin() || handleHistory();
                    case Protocol.CHANGE_PASSWORD -> handleChangePassword();
                    case Protocol.LOGOUT -> { out.writeUTF(Protocol.OK); out.flush(); yield false; }
                    default -> { sendErr("Lệnh không hợp lệ: " + cmd); yield false; }
                };
            }
        } catch (SocketTimeoutException e) {
            Log.info("Hết thời gian chờ, đóng kết nối " + describe());
        } catch (SSLException e) {
            Log.info("Bắt tay TLS thất bại với " + remote + " (client không dùng TLS?): " + e.getMessage());
        } catch (IOException e) {
            Log.info("Mất kết nối " + describe() + ": " + e.getMessage());
        } finally {
            ctx.sessions.remove(this);
            Log.info("Ngắt kết nối " + describe());
        }
    }

    private void sendErr(String reason) throws IOException {
        out.writeUTF(Protocol.ERR);
        out.writeUTF(reason);
        out.flush();
    }

    /** Gửi lỗi nếu chưa đăng nhập. Trả về true nếu đã đăng nhập. */
    private boolean requireLogin() throws IOException {
        if (user != null) return true;
        sendErr("Bạn chưa đăng nhập");
        return false;
    }

    private boolean handleLogin() throws IOException {
        String id = in.readUTF().strip();
        String pass = in.readUTF();
        UserStore.User u = ctx.users.authenticate(id, pass);
        if (u == null) {
            loginFails++;
            Log.info("Đăng nhập thất bại: '" + id + "' từ " + remote + " (lần " + loginFails + ")");
            if (loginFails >= MAX_LOGIN_FAILS) {
                sendErr("Sai thông tin đăng nhập quá " + MAX_LOGIN_FAILS + " lần, kết nối bị đóng");
                return false;
            }
            sendErr("Sai mã sinh viên hoặc mật khẩu");
            return true;
        }
        user = u;
        loginFails = 0;
        out.writeUTF(Protocol.OK);
        out.writeUTF(u.fullName());
        out.flush();
        Log.info("Đăng nhập: " + describe());
        return true;
    }

    private boolean handleList() throws IOException {
        List<AssignmentInfo> list = ctx.assignments.all();
        out.writeUTF(Protocol.OK);
        out.writeLong(System.currentTimeMillis());
        out.writeInt(list.size());
        for (AssignmentInfo a : list) {
            a.writeTo(out);
            out.writeInt(ctx.submissions.countFor(user.id(), a.id()));
        }
        out.flush();
        return true;
    }

    private boolean handleHistory() throws IOException {
        List<SubmissionRecord> list = ctx.submissions.historyOf(user.id());
        out.writeUTF(Protocol.OK);
        out.writeInt(list.size());
        for (SubmissionRecord r : list) r.writeTo(out);
        out.flush();
        return true;
    }

    private boolean handleChangePassword() throws IOException {
        String oldPass = in.readUTF();
        String newPass = in.readUTF();
        if (!requireLogin()) return true;
        try {
            ctx.users.changePassword(user.id(), oldPass, newPass);
        } catch (IllegalArgumentException e) {
            sendErr(e.getMessage());
            return true;
        }
        out.writeUTF(Protocol.OK);
        out.flush();
        Log.info("Đổi mật khẩu: " + user.id());
        return true;
    }

    private boolean handleSubmit() throws IOException {
        String assignmentId = in.readUTF();
        String rawName = in.readUTF();
        long size = in.readLong();
        String declaredSha = in.readUTF().toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis(); // thời điểm nộp tính theo đồng hồ server

        // ---- Kiểm tra trước khi nhận dữ liệu: client chưa gửi byte nào nên có thể từ chối ngay ----
        if (!requireLogin()) return true;
        AssignmentInfo a = ctx.assignments.get(assignmentId);
        if (a == null) {
            sendErr("Không tồn tại bài tập " + assignmentId);
            return true;
        }
        String safeName = rawName.length() > Protocol.MAX_FILENAME_LENGTH ? null : SubmissionStore.sanitizeFileName(rawName);
        if (safeName == null) {
            sendErr("Tên tệp không hợp lệ");
            return true;
        }
        String ext = FileRules.extensionOf(safeName);
        if (!a.isExtensionAllowed(safeName)) {
            sendErr("Định dạng ." + (ext.isEmpty() ? "(không có)" : ext) + " không được chấp nhận. Chỉ nhận: "
                    + String.join(", ", a.extensions()));
            Log.info("TỪ CHỐI (sai định dạng) " + user.id() + " → " + a.id() + ": " + safeName);
            return true;
        }
        if (size <= 0) {
            sendErr("Tệp rỗng");
            return true;
        }
        if (size > a.maxBytes()) {
            sendErr("Tệp quá lớn (" + FileRules.formatSize(size) + "), tối đa " + FileRules.formatSize(a.maxBytes()));
            Log.info("TỪ CHỐI (quá dung lượng) " + user.id() + " → " + a.id() + ": " + FileRules.formatSize(size));
            return true;
        }
        if (!HashUtil.isSha256Hex(declaredSha)) {
            sendErr("Mã SHA-256 của tệp không hợp lệ");
            return true;
        }

        SubmissionStore store = ctx.submissions;
        SubmissionStore.PartialUpload partial = store.partial(user.id(), a.id(), declaredSha);
        if (!store.tryLock(partial)) {
            sendErr("Tệp này đang được tải lên từ một kết nối khác của bạn");
            return true;
        }
        try {
            // ---- Nộp tiếp: server đã có sẵn bao nhiêu byte của đúng tệp này? ----
            long offset = Files.exists(partial.data()) ? Files.size(partial.data()) : 0;
            if (offset > size) {
                store.discard(partial);
                offset = 0;
            }
            long startTime = offset > 0 ? store.readStartTime(partial) : -1;
            if (startTime < 0) {
                startTime = now;
                store.writeStartTime(partial, now);
            }
            // Hạn nộp xét theo thời điểm BẮT ĐẦU nộp: nếu bắt đầu trước hạn mà bị rớt mạng thì vẫn được nộp tiếp.
            if (a.isOverdue(startTime)) {
                store.discard(partial);
                sendErr("Đã quá hạn nộp bài " + a.id() + " (hạn: " + AssignmentStore.formatDeadline(a.deadline()) + ")");
                Log.info("TỪ CHỐI (quá hạn) " + user.id() + " → " + a.id());
                return true;
            }

            out.writeUTF(Protocol.READY);
            out.writeLong(offset);
            out.flush();
            if (offset > 0) {
                Log.info("NỘP TIẾP " + user.id() + " → " + a.id() + ": " + safeName + " từ "
                        + FileRules.formatSize(offset) + " / " + FileRules.formatSize(size));
            }

            MessageDigest md = HashUtil.sha256();
            byte[] head = new byte[FileRules.HEADER_BYTES];
            int headLen = 0;
            byte[] buf = new byte[Protocol.BUFFER_SIZE];

            // Nạp lại phần đã nhận trước đó vào bộ tính SHA-256 và phần đầu tệp
            if (offset > 0) {
                try (InputStream old = Files.newInputStream(partial.data())) {
                    int n;
                    while ((n = old.read(buf)) > 0) {
                        md.update(buf, 0, n);
                        headLen = fillHead(head, headLen, buf, n);
                    }
                }
            }

            // ---- Nhận phần còn lại (ghi nối vào tệp tạm; mất kết nối thì phần đã nhận vẫn còn) ----
            long remaining = size - offset;
            Throttle throttle = new Throttle();
            try (OutputStream fo = Files.newOutputStream(partial.data(), StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                while (remaining > 0) {
                    int n = in.read(buf, 0, (int) Math.min(throttle.chunkSize(buf.length), remaining));
                    if (n < 0) throw new EOFException("client ngắt kết nối khi đang gửi tệp");
                    fo.write(buf, 0, n);
                    md.update(buf, 0, n);
                    headLen = fillHead(head, headLen, buf, n);
                    remaining -= n;
                    throttle.received(n);
                }
            }

            // ---- Kiểm tra sau khi nhận đủ ----
            String sha = HashUtil.toHex(md.digest());
            if (!sha.equals(declaredSha)) {
                store.discard(partial);
                sendErr("Dữ liệu nhận được không khớp mã SHA-256 (tệp bị lỗi khi truyền hoặc bị sửa trong lúc nộp). Vui lòng nộp lại.");
                Log.info("TỪ CHỐI (sai SHA-256) " + user.id() + " → " + a.id() + ": " + safeName);
                return true;
            }
            String contentError = FileRules.checkContent(ext, head, headLen);
            if (contentError != null) {
                store.discard(partial);
                sendErr(contentError);
                Log.info("TỪ CHỐI (nội dung sai định dạng) " + user.id() + " → " + a.id() + ": " + safeName);
                return true;
            }

            SubmissionRecord rec = store.save(user.id(), a, safeName, partial.data(), size, sha, startTime);
            store.discard(partial);
            out.writeUTF(Protocol.OK);
            rec.writeTo(out);
            out.flush();
            Log.info("NHẬN BÀI " + user.id() + " → " + a.id() + " lần " + rec.version() + ": "
                    + safeName + " (" + FileRules.formatSize(size) + ") → " + rec.storedPath());
            return true;
        } finally {
            store.unlock(partial);
        }
    }

    private static int fillHead(byte[] head, int headLen, byte[] buf, int n) {
        if (headLen < head.length) {
            int c = Math.min(n, head.length - headLen);
            System.arraycopy(buf, 0, head, headLen, c);
            headLen += c;
        }
        return headLen;
    }

    /** Giới hạn tốc độ nhận để một sinh viên không chiếm hết băng thông mạng LAN. */
    private final class Throttle {
        private int kbps = ctx.maxKbps;
        private long start = System.nanoTime();
        private long bytes;

        int chunkSize(int max) {
            return kbps > 0 ? Math.max(1024, Math.min(max, kbps * 1024 / 10)) : max;
        }

        void received(int n) throws InterruptedIOException {
            int current = ctx.maxKbps;
            if (current != kbps) {           // giảng viên đổi giới hạn khi đang nhận → tính lại từ đầu
                kbps = current;
                start = System.nanoTime();
                bytes = 0;
            }
            if (kbps <= 0) return;
            bytes += n;
            long expected = bytes * 1_000_000_000L / (kbps * 1024L);
            long ahead = expected - (System.nanoTime() - start);
            if (ahead > 0) {
                try {
                    Thread.sleep(ahead / 1_000_000, (int) (ahead % 1_000_000));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException();
                }
            }
        }
    }
}
