package server;

import common.AssignmentInfo;
import common.FileRules;
import common.HashUtil;
import common.Protocol;

import javax.net.ServerSocketFactory;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.GraphicsEnvironment;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.BindException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

public final class ServerMain {
    private static final String USAGE = """
            Cách dùng: java -jar server.jar [tùy chọn]
              --port <cổng>          cổng TCP (mặc định %d)
              --data <thư mục>       chứa users.txt, assignments.txt, server.p12 (mặc định data)
              --storage <thư mục>    nơi lưu bài nộp (mặc định submissions)
              --no-tls               không mã hóa (dùng để so sánh khi bắt gói tin bằng Wireshark)
              --keystore-pass <mk>   mật khẩu kho khóa TLS (mặc định nopbai-server)
              --max-kbps <số>        giới hạn tốc độ nhận mỗi client, KB/s (mặc định 0 = không giới hạn)
              --nogui                chạy ở chế độ console, không mở giao diện
            java -jar server.jar --hash <mssv> <matkhau>   tạo một dòng cho users.txt""".formatted(Protocol.DEFAULT_PORT);

    public static void main(String[] args) throws Exception {
        int port = Protocol.DEFAULT_PORT;
        Path dataDir = Path.of("data");
        Path storageDir = Path.of("submissions");
        boolean tls = true;
        boolean gui = !GraphicsEnvironment.isHeadless();
        String keystorePass = "nopbai-server";
        int maxKbps = 0;

        try {
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--port" -> port = Integer.parseInt(args[++i]);
                    case "--data" -> dataDir = Path.of(args[++i]);
                    case "--storage" -> storageDir = Path.of(args[++i]);
                    case "--no-tls" -> tls = false;
                    case "--keystore-pass" -> keystorePass = args[++i];
                    case "--max-kbps" -> maxKbps = Integer.parseInt(args[++i]);
                    case "--nogui" -> gui = false;
                    case "--hash" -> {
                        System.out.println(args[i + 1] + "|<Họ tên>|" + HashUtil.hashPassword(args[i + 1], args[i + 2]));
                        return;
                    }
                    default -> throw new IllegalArgumentException(args[i]);
                }
            }
        } catch (RuntimeException e) {
            System.out.println(USAGE);
            return;
        }

        if (gui) {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) { }
        }

        UserStore users;
        AssignmentStore assignments;
        SubmissionStore submissions;
        try {
            users = new UserStore(dataDir.resolve("users.txt"));
            assignments = new AssignmentStore(dataDir.resolve("assignments.txt"));
            submissions = new SubmissionStore(storageDir);
        } catch (IOException e) {
            fail("Không đọc được dữ liệu: " + e.getMessage(), gui);
            return;
        }

        TlsSupport.Result tlsResult = null;
        if (tls) {
            try {
                tlsResult = TlsSupport.load(dataDir.resolve("server.p12"), keystorePass.toCharArray());
            } catch (Exception e) {
                fail("Không khởi tạo được TLS: " + e.getMessage() + "\nCó thể chạy không mã hóa bằng --no-tls", gui);
                return;
            }
        }

        ServerContext ctx = new ServerContext(users, assignments, submissions, port, tls,
                tlsResult != null ? tlsResult.fingerprint() : null);
        ctx.maxKbps = maxKbps;
        ServerCore core = new ServerCore(ctx);
        try {
            core.start(tlsResult != null ? tlsResult.factory() : ServerSocketFactory.getDefault());
        } catch (BindException e) {
            fail("Cổng " + port + " đang được chương trình khác sử dụng.\nHãy chạy với tham số --port <cổng khác>.", gui);
            return;
        }

        printBanner(ctx);
        if (gui) {
            SwingUtilities.invokeLater(() -> new ServerFrame(core).setVisible(true));
        } else {
            System.out.println("Gõ 'help' để xem lệnh quản trị.\n");
            adminConsole(core);
        }
    }

    private static void fail(String msg, boolean gui) {
        System.err.println(msg);
        if (gui) JOptionPane.showMessageDialog(null, msg, "Không khởi động được server", JOptionPane.ERROR_MESSAGE);
        System.exit(1);
    }

    private static void printBanner(ServerContext ctx) {
        System.out.println("==============================================");
        System.out.println("  HỆ THỐNG NỘP BÀI TẬP - SERVER");
        System.out.println("==============================================");
        System.out.println("Cổng TCP      : " + ctx.port + "   (tìm server qua UDP: " + Protocol.DISCOVERY_PORT + ")");
        System.out.println("Mã hóa        : " + (ctx.tls ? "TLS" : "KHÔNG (--no-tls)"));
        if (ctx.tls) System.out.println("Vân tay TLS   : " + ctx.fingerprint);
        for (String ip : ServerCore.lanAddresses()) System.out.println("Địa chỉ LAN   : " + ip);
        System.out.println("Sinh viên     : " + ctx.users.count());
        System.out.println("Bài tập       : " + ctx.assignments.all().size());
        System.out.println("Thư mục lưu   : " + ctx.submissions.root());
        if (ctx.maxKbps > 0) System.out.println("Giới hạn tốc độ: " + ctx.maxKbps + " KB/s mỗi client");
        System.out.println();
    }

    private static void adminConsole(ServerCore core) {
        ServerContext ctx = core.ctx;
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        while (true) {
            String line;
            try {
                line = br.readLine();
            } catch (IOException e) {
                return;
            }
            if (line == null) return; // không có console (chạy nền) → server vẫn hoạt động
            String[] cmd = line.strip().split("\\s+");
            switch (cmd[0].toLowerCase()) {
                case "" -> { }
                case "help" -> System.out.println("""
                        Lệnh: online        - danh sách kết nối hiện tại
                              assignments   - danh sách bài tập
                              stats         - số sinh viên đã nộp mỗi bài
                              limit <KB/s>  - giới hạn tốc độ nhận mỗi client (0 = không giới hạn)
                              reload        - đọc lại users.txt và assignments.txt
                              quit          - tắt server""");
                case "online" -> {
                    System.out.println("Đang có " + ctx.sessions.size() + " kết nối:");
                    ctx.sessions.forEach(h -> System.out.println("  - " + h.describe()));
                }
                case "assignments" -> {
                    long now = System.currentTimeMillis();
                    for (AssignmentInfo a : ctx.assignments.all()) {
                        System.out.printf("  %-6s %-40s hạn %s %s | %s | ≤ %s%n", a.id(), a.title(),
                                AssignmentStore.formatDeadline(a.deadline()), a.isOverdue(now) ? "(ĐÃ HẾT HẠN)" : "",
                                String.join(",", a.extensions()), FileRules.formatSize(a.maxBytes()));
                    }
                }
                case "stats" -> {
                    System.out.println("Tổng số lần nộp: " + ctx.submissions.total());
                    for (AssignmentInfo a : ctx.assignments.all()) {
                        System.out.printf("  %-6s %d/%d sinh viên đã nộp%n", a.id(),
                                ctx.submissions.studentsOf(a.id()).size(), ctx.users.count());
                    }
                }
                case "limit" -> {
                    try {
                        ctx.maxKbps = Math.max(0, Integer.parseInt(cmd[1]));
                        Log.info("Giới hạn tốc độ nhận: " + (ctx.maxKbps == 0 ? "không giới hạn" : ctx.maxKbps + " KB/s mỗi client"));
                    } catch (RuntimeException e) {
                        System.out.println("Cách dùng: limit <KB/s>");
                    }
                }
                case "reload" -> {
                    try {
                        ctx.users.reload();
                        ctx.assignments.reload();
                        Log.info("Đã nạp lại: " + ctx.users.count() + " sinh viên, "
                                + ctx.assignments.all().size() + " bài tập");
                    } catch (IOException e) {
                        Log.warn("Không nạp lại được: " + e.getMessage());
                    }
                }
                case "quit", "exit" -> {
                    core.stop();
                    System.exit(0);
                }
                default -> System.out.println("Lệnh không hợp lệ. Gõ 'help'.");
            }
        }
    }
}
