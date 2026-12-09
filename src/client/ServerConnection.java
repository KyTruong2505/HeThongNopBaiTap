package client;

import common.AssignmentInfo;
import common.HashUtil;
import common.Protocol;
import common.SubmissionRecord;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/**
 * Kết nối TCP (có thể bọc TLS) tới server. Mỗi phương thức gửi một yêu cầu và chờ phản hồi.
 * IOException = mất kết nối (có thể gọi reconnect()); ServerException = server từ chối yêu cầu.
 */
public class ServerConnection implements Closeable {
    public record AssignmentView(AssignmentInfo info, int submissions) {}
    public record AssignmentList(long serverTime, List<AssignmentView> items) {}
    /** resumedFrom > 0: server đã có sẵn bấy nhiêu byte từ lần gửi bị gián đoạn trước. */
    public record SubmitResult(SubmissionRecord receipt, long resumedFrom, boolean verified) {}

    /** Quyết định có tin chứng chỉ của server hay không (ghim vân tay, xem CertificatePins). */
    public interface FingerprintVerifier {
        boolean verify(String server, String fingerprint);
    }

    public interface UploadListener {
        void onProgress(long sent, long total);
    }

    public interface Call<T> {
        T run() throws IOException, ServerException;
    }

    /** Người dùng bấm "Dừng" khi đang tải lên. */
    public static class UploadCancelledException extends Exception {
        public final long sent;
        public final long total;

        UploadCancelledException(long sent, long total) {
            super("Đã dừng tải lên");
            this.sent = sent;
            this.total = total;
        }
    }

    private final String host;
    private final int port;
    private final boolean tls;
    private final FingerprintVerifier verifier;
    private Socket socket;
    private DataInputStream in;
    private DataOutputStream out;
    private String fingerprint;
    private String studentId;
    private String password;

    public ServerConnection(String host, int port, boolean tls, FingerprintVerifier verifier) throws IOException {
        this.host = host;
        this.port = port;
        this.tls = tls;
        this.verifier = verifier;
        open();
    }

    private void open() throws IOException {
        InetSocketAddress addr = new InetSocketAddress(host, port);
        Socket s;
        if (tls) {
            SSLSocket ss;
            try {
                // Chứng chỉ server là tự ký nên không kiểm tra theo CA; thay vào đó ghim vân tay (giống SSH).
                SSLContext ctx = SSLContext.getInstance("TLS");
                ctx.init(null, new TrustManager[]{new AcceptForPinningTrustManager()}, null);
                ss = (SSLSocket) ctx.getSocketFactory().createSocket();
            } catch (GeneralSecurityException e) {
                throw new IOException("Không khởi tạo được TLS: " + e.getMessage(), e);
            }
            ss.connect(addr, 5000);
            ss.setSoTimeout(15_000);
            try {
                ss.startHandshake();
            } catch (SSLException e) {
                ss.close();
                throw new IOException("Không thiết lập được kết nối mã hóa TLS. Server có thể đang chạy chế độ "
                        + "không mã hóa: hãy bỏ chọn \"Mã hóa TLS\".", e);
            }
            try {
                X509Certificate cert = (X509Certificate) ss.getSession().getPeerCertificates()[0];
                fingerprint = HashUtil.fingerprint(cert.getEncoded());
            } catch (GeneralSecurityException e) {
                ss.close();
                throw new IOException("Chứng chỉ server không hợp lệ", e);
            }
            // Kiểm tra vân tay TRƯỚC khi gửi mật khẩu
            if (!verifier.verify(address(), fingerprint)) {
                ss.close();
                throw new IOException("Đã hủy kết nối: chứng chỉ server không được tin cậy");
            }
            s = ss;
        } else {
            s = new Socket();
            s.connect(addr, 5000);
        }
        s.setSoTimeout(60_000);
        s.setTcpNoDelay(true);
        socket = s;
        in = new DataInputStream(new BufferedInputStream(s.getInputStream(), Protocol.BUFFER_SIZE));
        out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), Protocol.BUFFER_SIZE));
    }

    public String address() {
        return host + ":" + port;
    }

    public boolean isTls() {
        return tls;
    }

    public String fingerprint() {
        return fingerprint;
    }

    private void expectOk() throws IOException, ServerException {
        String status = in.readUTF();
        if (Protocol.ERR.equals(status)) throw new ServerException(in.readUTF());
        if (!Protocol.OK.equals(status)) throw new IOException("Phản hồi không hợp lệ từ server: " + status);
    }

    /** @return họ tên sinh viên */
    public synchronized String login(String id, String pass) throws IOException, ServerException {
        out.writeUTF(Protocol.LOGIN);
        out.writeUTF(id);
        out.writeUTF(pass);
        out.flush();
        expectOk();
        studentId = id;
        password = pass;
        return in.readUTF();
    }

    /** Mở kết nối mới và đăng nhập lại bằng thông tin đã dùng. */
    public synchronized void reconnect() throws IOException, ServerException {
        closeSocket();
        open();
        if (studentId != null) login(studentId, password);
    }

    /** Thực hiện lệnh; nếu mất kết nối thì tự kết nối lại một lần rồi thử lại. */
    public <T> T withReconnect(Call<T> call) throws IOException, ServerException {
        try {
            return call.run();
        } catch (IOException e) {
            reconnect();
            return call.run();
        }
    }

    public synchronized AssignmentList listAssignments() throws IOException, ServerException {
        out.writeUTF(Protocol.LIST);
        out.flush();
        expectOk();
        long serverTime = in.readLong();
        int n = in.readInt();
        List<AssignmentView> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            AssignmentInfo a = AssignmentInfo.readFrom(in);
            list.add(new AssignmentView(a, in.readInt()));
        }
        return new AssignmentList(serverTime, list);
    }

    public synchronized List<SubmissionRecord> history() throws IOException, ServerException {
        out.writeUTF(Protocol.HISTORY);
        out.flush();
        expectOk();
        int n = in.readInt();
        List<SubmissionRecord> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) list.add(SubmissionRecord.readFrom(in));
        return list;
    }

    public synchronized void changePassword(String oldPass, String newPass) throws IOException, ServerException {
        out.writeUTF(Protocol.CHANGE_PASSWORD);
        out.writeUTF(oldPass);
        out.writeUTF(newPass);
        out.flush();
        expectOk();
        password = newPass;
    }

    /** Tính SHA-256 của tệp (gửi kèm yêu cầu nộp để server kiểm tra toàn vẹn và nhận diện khi nộp tiếp). */
    public static String hashFile(Path file, LongConsumer progress) throws IOException {
        MessageDigest md = HashUtil.sha256();
        byte[] buf = new byte[Protocol.BUFFER_SIZE];
        long done = 0;
        try (InputStream fi = Files.newInputStream(file)) {
            int n;
            while ((n = fi.read(buf)) > 0) {
                md.update(buf, 0, n);
                done += n;
                progress.accept(done);
            }
        }
        return HashUtil.toHex(md.digest());
    }

    /**
     * Nộp tệp. Server kiểm tra hạn nộp/định dạng/kích thước trước khi nhận dữ liệu, trả về vị trí bắt đầu
     * (offset > 0 nếu đã nhận một phần trước đó), rồi kiểm tra SHA-256 và nội dung sau khi nhận đủ.
     */
    public synchronized SubmitResult submit(String assignmentId, Path file, String sha256,
                                            UploadListener listener, BooleanSupplier cancelled)
            throws IOException, ServerException, UploadCancelledException {
        long size = Files.size(file);
        out.writeUTF(Protocol.SUBMIT);
        out.writeUTF(assignmentId);
        out.writeUTF(file.getFileName().toString());
        out.writeLong(size);
        out.writeUTF(sha256);
        out.flush();

        String status = in.readUTF();
        if (Protocol.ERR.equals(status)) throw new ServerException(in.readUTF());
        if (!Protocol.READY.equals(status)) throw new IOException("Phản hồi không hợp lệ từ server: " + status);
        long offset = in.readLong();
        if (offset < 0 || offset > size) throw new IOException("Vị trí nộp tiếp không hợp lệ: " + offset);

        byte[] buf = new byte[Protocol.BUFFER_SIZE];
        long sent = offset;
        listener.onProgress(sent, size);
        try (FileChannel ch = FileChannel.open(file, StandardOpenOption.READ)) {
            ch.position(offset);
            InputStream fi = Channels.newInputStream(ch);
            while (sent < size) {
                if (cancelled.getAsBoolean()) {
                    closeSocket(); // ngắt giữa chừng; server giữ phần đã nhận để nộp tiếp
                    throw new UploadCancelledException(sent, size);
                }
                int n = fi.read(buf, 0, (int) Math.min(buf.length, size - sent));
                if (n < 0) throw new IOException("Tệp bị thay đổi trong lúc gửi");
                out.write(buf, 0, n);
                sent += n;
                listener.onProgress(sent, size);
            }
        }
        out.flush();

        expectOk();
        SubmissionRecord rec = SubmissionRecord.readFrom(in);
        return new SubmitResult(rec, offset, rec.sha256().equalsIgnoreCase(sha256));
    }

    private void closeSocket() {
        try {
            if (socket != null) socket.close();
        } catch (IOException ignored) { }
    }

    @Override
    public void close() {
        try {
            synchronized (this) {
                if (socket != null && !socket.isClosed()) {
                    socket.setSoTimeout(1000);
                    out.writeUTF(Protocol.LOGOUT);
                    out.flush();
                    in.readUTF();
                }
            }
        } catch (IOException ignored) {
        } finally {
            closeSocket();
        }
    }

    /**
     * Chấp nhận chứng chỉ trong lúc bắt tay TLS; việc tin cậy được quyết định ngay sau đó bằng cách
     * so vân tay với bản đã ghim (FingerprintVerifier), trước khi gửi bất kỳ dữ liệu nào.
     */
    private static final class AcceptForPinningTrustManager implements X509TrustManager {
        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            if (chain == null || chain.length == 0) throw new CertificateException("Server không gửi chứng chỉ");
            chain[0].checkValidity();
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            throw new CertificateException("Không dùng xác thực client");
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
