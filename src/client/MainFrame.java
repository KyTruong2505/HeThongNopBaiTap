package client;

import client.ServerConnection.AssignmentView;
import client.ServerConnection.SubmitResult;
import client.ServerConnection.UploadCancelledException;
import common.AssignmentInfo;
import common.FileRules;
import common.Protocol;
import common.SubmissionRecord;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

/** Cửa sổ chính: danh sách bài tập, chọn tệp, nộp bài, xem biên nhận và lịch sử nộp. */
public class MainFrame extends JFrame {
    static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(ZoneId.systemDefault());
    static final DateTimeFormatter TIME_SEC_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")
            .withZone(ZoneId.systemDefault());
    private static final Color RED = new Color(0xB3261E);
    private static final Color GREEN = new Color(0x1B7F3B);
    private static final int MAX_RETRIES = 5;
    private static final int RETRY_DELAY_SECONDS = 3;

    private final ServerConnection conn;
    private final AssignmentModel assignmentModel = new AssignmentModel();
    private final HistoryModel historyModel = new HistoryModel();
    private final JTable assignmentTable = new JTable(assignmentModel);
    private final JTextArea descArea = new JTextArea(4, 40);
    private final JTextField fileField = new JTextField();
    private final JButton chooseButton = new JButton("Chọn tệp...");
    private final JButton submitButton = new JButton("Nộp bài");
    private final JButton stopButton = new JButton("Dừng");
    private final JButton refreshButton = new JButton("Làm mới");
    private final JButton passwordButton = new JButton("Đổi mật khẩu");
    private final JProgressBar progress = new JProgressBar(0, 1000);
    private final JTextArea resultArea = new JTextArea(8, 40);
    private Path selectedFile;
    private boolean busy;
    private boolean lost;
    private volatile boolean cancelRequested;
    /** Chênh lệch đồng hồ server - client, để hiển thị thời gian còn lại theo giờ server. */
    private volatile long clockOffset;

    public MainFrame(ServerConnection conn, String studentId, String fullName) {
        super("Nộp bài tập - " + fullName + " (" + studentId + ")");
        this.conn = conn;
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (busy && JOptionPane.showConfirmDialog(MainFrame.this,
                        "Đang nộp bài. Thoát bây giờ? (Lần sau nộp lại cùng tệp sẽ được nộp tiếp từ chỗ dừng.)",
                        "Xác nhận", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
                cancelRequested = true;
                conn.close();
                System.exit(0);
            }
        });

        // ---- Thanh trên cùng ----
        JPanel top = new JPanel(new BorderLayout());
        top.setBorder(BorderFactory.createEmptyBorder(8, 10, 4, 10));
        JPanel who = new JPanel(new GridLayout(2, 1));
        JLabel name = new JLabel("Sinh viên: " + fullName + "  •  MSSV: " + studentId);
        name.setFont(name.getFont().deriveFont(Font.BOLD));
        JLabel server = new JLabel("Server: " + conn.address() + "  •  "
                + (conn.isTls() ? "Kết nối được mã hóa TLS" : "Kết nối KHÔNG mã hóa"));
        server.setForeground(conn.isTls() ? GREEN : RED);
        if (conn.isTls()) server.setToolTipText("Vân tay chứng chỉ: " + conn.fingerprint());
        who.add(name);
        who.add(server);
        top.add(who, BorderLayout.WEST);
        JPanel topButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        JButton logoutButton = new JButton("Đăng xuất");
        topButtons.add(refreshButton);
        topButtons.add(passwordButton);
        topButtons.add(logoutButton);
        top.add(topButtons, BorderLayout.EAST);

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Nộp bài", buildSubmitTab());
        tabs.addTab("Lịch sử nộp bài", buildHistoryTab());

        add(top, BorderLayout.NORTH);
        add(tabs, BorderLayout.CENTER);

        refreshButton.addActionListener(e -> refreshAll());
        passwordButton.addActionListener(e -> changePassword());
        logoutButton.addActionListener(e -> {
            if (busy) return;
            conn.close();
            dispose();
            new LoginFrame().setVisible(true);
        });

        new Timer(30_000, e -> assignmentModel.tick()).start(); // cập nhật cột "Còn lại"

        setSize(1000, 700);
        setMinimumSize(new Dimension(780, 540));
        setLocationRelativeTo(null);
        refreshAll();
    }

    private JPanel buildSubmitTab() {
        assignmentTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        assignmentTable.setRowHeight(24);
        assignmentTable.setDefaultRenderer(Object.class, new AssignmentRenderer());
        int[] widths = {60, 260, 130, 110, 130, 80, 100};
        for (int i = 0; i < widths.length; i++) assignmentTable.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        assignmentTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) onAssignmentSelected();
        });

        descArea.setEditable(false);
        descArea.setLineWrap(true);
        descArea.setWrapStyleWord(true);
        JScrollPane descScroll = new JScrollPane(descArea);
        descScroll.setBorder(BorderFactory.createTitledBorder("Yêu cầu bài tập"));

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(assignmentTable), descScroll);
        split.setResizeWeight(0.65);

        fileField.setEditable(false);
        JPanel fileRow = new JPanel(new BorderLayout(6, 0));
        fileRow.add(new JLabel("Tệp bài làm:"), BorderLayout.WEST);
        fileRow.add(fileField, BorderLayout.CENTER);
        JPanel fileButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        fileButtons.add(chooseButton);
        submitButton.setFont(submitButton.getFont().deriveFont(Font.BOLD));
        fileButtons.add(submitButton);
        fileButtons.add(stopButton);
        fileRow.add(fileButtons, BorderLayout.EAST);

        progress.setStringPainted(true);
        progress.setString("");

        resultArea.setEditable(false);
        resultArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane resultScroll = new JScrollPane(resultArea);
        resultScroll.setBorder(BorderFactory.createTitledBorder("Kết quả từ server"));

        JPanel bottom = new JPanel(new BorderLayout(0, 6));
        bottom.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
        JPanel ctrl = new JPanel(new BorderLayout(0, 6));
        ctrl.add(fileRow, BorderLayout.NORTH);
        ctrl.add(progress, BorderLayout.SOUTH);
        bottom.add(ctrl, BorderLayout.NORTH);
        bottom.add(resultScroll, BorderLayout.CENTER);

        chooseButton.addActionListener(e -> chooseFile());
        submitButton.addActionListener(e -> submit());
        stopButton.addActionListener(e -> {
            cancelRequested = true;
            stopButton.setEnabled(false);
            progress.setString("Đang dừng...");
        });

        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JSplitPane main = new JSplitPane(JSplitPane.VERTICAL_SPLIT, split, bottom);
        main.setResizeWeight(0.6);
        panel.add(main, BorderLayout.CENTER);
        updateButtons();
        return panel;
    }

    private JPanel buildHistoryTab() {
        JTable table = new JTable(historyModel);
        table.setRowHeight(22);
        int[] widths = {150, 60, 45, 220, 80, 140, 200};
        for (int i = 0; i < widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        panel.add(new JScrollPane(table), BorderLayout.CENTER);
        return panel;
    }

    private AssignmentView selectedAssignment() {
        int row = assignmentTable.getSelectedRow();
        return row < 0 ? null : assignmentModel.get(assignmentTable.convertRowIndexToModel(row));
    }

    private long serverNow() {
        return System.currentTimeMillis() + clockOffset;
    }

    private void onAssignmentSelected() {
        AssignmentView v = selectedAssignment();
        if (v == null) {
            descArea.setText("");
        } else {
            AssignmentInfo a = v.info();
            descArea.setText(a.title() + "\n"
                    + "Hạn nộp: " + TIME_FMT.format(Instant.ofEpochMilli(a.deadline()))
                    + "   |   Định dạng: " + String.join(", ", a.extensions())
                    + "   |   Tối đa: " + FileRules.formatSize(a.maxBytes()) + "\n\n"
                    + (a.description().isEmpty() ? "(Không có mô tả)" : a.description()));
            descArea.setCaretPosition(0);
        }
        updateButtons();
    }

    private void updateButtons() {
        chooseButton.setEnabled(!busy);
        refreshButton.setEnabled(!busy);
        passwordButton.setEnabled(!busy);
        submitButton.setEnabled(!busy && selectedFile != null && selectedAssignment() != null);
        stopButton.setEnabled(busy);
        assignmentTable.setEnabled(!busy);
    }

    private void chooseFile() {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Chọn tệp bài làm");
        AssignmentView v = selectedAssignment();
        if (v != null) {
            fc.setFileFilter(new FileNameExtensionFilter("Định dạng cho phép (" + String.join(", ", v.info().extensions()) + ")",
                    v.info().extensions().toArray(new String[0])));
        }
        if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            selectedFile = fc.getSelectedFile().toPath();
            try {
                fileField.setText(selectedFile + "  (" + FileRules.formatSize(Files.size(selectedFile)) + ")");
            } catch (IOException e) {
                fileField.setText(selectedFile.toString());
            }
            progress.setValue(0);
            progress.setString("");
            updateButtons();
        }
    }

    /** Một bước hiển thị trên thanh tiến trình; permille = -1 nghĩa là giữ nguyên vị trí. */
    private record Step(String text, int permille) {}

    private void submit() {
        AssignmentView v = selectedAssignment();
        if (v == null || selectedFile == null) return;
        AssignmentInfo a = v.info();
        long size;
        try {
            size = Files.size(selectedFile);
        } catch (IOException e) {
            showError("Không đọc được tệp: " + e.getMessage());
            return;
        }

        // Kiểm tra sơ bộ phía client (server vẫn là nơi quyết định cuối cùng)
        List<String> warnings = new ArrayList<>();
        if (a.isOverdue(serverNow())) warnings.add("• Bài tập đã quá hạn nộp.");
        if (!a.isExtensionAllowed(selectedFile.getFileName().toString()))
            warnings.add("• Định dạng tệp không nằm trong danh sách cho phép: " + String.join(", ", a.extensions()));
        if (size > a.maxBytes())
            warnings.add("• Tệp (" + FileRules.formatSize(size) + ") vượt dung lượng tối đa " + FileRules.formatSize(a.maxBytes()));
        String question = warnings.isEmpty()
                ? "Nộp tệp \"" + selectedFile.getFileName() + "\" (" + FileRules.formatSize(size) + ") cho bài " + a.id() + "?"
                        + (v.submissions() > 0 ? "\n(Bạn đã nộp " + v.submissions() + " lần, lần này sẽ được lưu thành phiên bản mới.)" : "")
                : "Tệp có thể bị server từ chối:\n" + String.join("\n", warnings) + "\n\nVẫn gửi lên server?";
        if (JOptionPane.showConfirmDialog(this, question, "Xác nhận nộp bài", JOptionPane.YES_NO_OPTION,
                warnings.isEmpty() ? JOptionPane.QUESTION_MESSAGE : JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return;

        Path file = selectedFile;
        busy = true;
        cancelRequested = false;
        updateButtons();
        progress.setValue(0);
        resultArea.setText("");

        new SwingWorker<SubmitResult, Step>() {
            @Override
            protected SubmitResult doInBackground() throws Exception {
                publish(new Step("Đang tính mã SHA-256 của tệp...", 0));
                String sha = ServerConnection.hashFile(file, done ->
                        publish(new Step("Đang tính mã SHA-256 của tệp...", (int) (done * 1000 / size))));

                int attempt = 0;
                while (true) {
                    long[] startAt = {-1, 0}; // {byte bắt đầu, thời điểm bắt đầu} để tính tốc độ
                    try {
                        return conn.submit(a.id(), file, sha, (sent, total) -> {
                            long now = System.nanoTime();
                            if (startAt[0] < 0) { startAt[0] = sent; startAt[1] = now; }
                            double secs = (now - startAt[1]) / 1e9;
                            String speed = secs > 0.3 ? "  •  " + FileRules.formatSize((long) ((sent - startAt[0]) / secs)) + "/s" : "";
                            String resumed = startAt[0] > 0 ? "  (nộp tiếp từ " + FileRules.formatSize(startAt[0]) + ")" : "";
                            publish(new Step(sent >= total ? "Đang chờ server kiểm tra..."
                                    : "Đang tải lên " + FileRules.formatSize(sent) + " / " + FileRules.formatSize(total) + speed + resumed,
                                    (int) (sent * 1000 / total)));
                        }, () -> cancelRequested);
                    } catch (UploadCancelledException e) {
                        try {
                            conn.reconnect(); // để các thao tác sau vẫn dùng được
                        } catch (IOException | ServerException ignored) { }
                        throw e;
                    } catch (IOException e) {
                        if (cancelRequested || ++attempt > MAX_RETRIES) throw e;
                        for (int s = RETRY_DELAY_SECONDS; s > 0; s--) {
                            publish(new Step("Mất kết nối, thử kết nối lại (lần " + attempt + "/" + MAX_RETRIES + ") sau " + s + " giây...", -1));
                            Thread.sleep(1000);
                            if (cancelRequested) throw e;
                        }
                        try {
                            conn.reconnect();
                        } catch (IOException again) {
                            // server chưa sẵn sàng, thử lại ở vòng sau
                        }
                    }
                }
            }

            @Override
            protected void process(List<Step> chunks) {
                Step s = chunks.get(chunks.size() - 1);
                if (s.permille() >= 0) progress.setValue(s.permille());
                if (!cancelRequested) progress.setString(s.text());
            }

            @Override
            protected void done() {
                busy = false;
                updateButtons();
                try {
                    showReceipt(get());
                    refreshAll();
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause();
                    if (cause instanceof UploadCancelledException uc) {
                        progress.setString("Đã dừng");
                        resultArea.setForeground(Color.DARK_GRAY);
                        resultArea.setText("⏸ ĐÃ DỪNG TẢI LÊN tại " + FileRules.formatSize(uc.sent) + " / " + FileRules.formatSize(uc.total)
                                + " (" + (uc.sent * 100 / uc.total) + "%).\n"
                                + "Server giữ phần đã nhận trong 24 giờ. Bấm \"Nộp bài\" với cùng tệp để nộp tiếp từ chỗ dừng.");
                    } else if (cause instanceof ServerException se) {
                        progress.setValue(0);
                        progress.setString("Bị từ chối");
                        resultArea.setForeground(RED);
                        resultArea.setText("✘ SERVER TỪ CHỐI BÀI NỘP\nLý do: " + se.getMessage());
                    } else {
                        progress.setString("Lỗi kết nối");
                        connectionLost(cause);
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }

    private void showReceipt(SubmitResult r) {
        SubmissionRecord rec = r.receipt();
        progress.setValue(1000);
        progress.setString("Nộp bài thành công");
        resultArea.setForeground(GREEN);
        resultArea.setText("""
                ✔ NỘP BÀI THÀNH CÔNG
                Mã biên nhận  : %s
                Bài tập       : %s (lần nộp thứ %d)
                Tệp           : %s (%s)%s
                Thời gian nộp : %s (giờ server)
                Lưu tại       : %s
                SHA-256       : %s
                Đối chiếu     : %s"""
                .formatted(rec.receiptId(), rec.assignmentId(), rec.version(), rec.fileName(),
                        FileRules.formatSize(rec.size()),
                        r.resumedFrom() > 0 ? "\nNộp tiếp      : server đã có sẵn " + FileRules.formatSize(r.resumedFrom())
                                + " từ lần gửi bị gián đoạn trước" : "",
                        TIME_SEC_FMT.format(Instant.ofEpochMilli(rec.time())), rec.storedPath(), rec.sha256(),
                        r.verified() ? "Server và máy bạn tính ra cùng mã SHA-256, dữ liệu toàn vẹn"
                                : "KHÔNG KHỚP, hãy nộp lại!"));
        resultArea.setCaretPosition(0);
    }

    private void changePassword() {
        JPasswordField oldPass = new JPasswordField(15);
        JPasswordField newPass = new JPasswordField(15);
        JPasswordField confirm = new JPasswordField(15);
        JPanel form = new JPanel(new GridLayout(3, 2, 6, 6));
        form.add(new JLabel("Mật khẩu hiện tại:"));
        form.add(oldPass);
        form.add(new JLabel("Mật khẩu mới:"));
        form.add(newPass);
        form.add(new JLabel("Nhập lại mật khẩu mới:"));
        form.add(confirm);
        if (JOptionPane.showConfirmDialog(this, form, "Đổi mật khẩu", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
        String o = new String(oldPass.getPassword());
        String n = new String(newPass.getPassword());
        if (!n.equals(new String(confirm.getPassword()))) {
            showError("Mật khẩu nhập lại không khớp");
            return;
        }
        if (n.length() < Protocol.MIN_PASSWORD_LENGTH) {
            showError("Mật khẩu mới phải có ít nhất " + Protocol.MIN_PASSWORD_LENGTH + " ký tự");
            return;
        }
        runTask(() -> {
            conn.changePassword(o, n);
            return null;
        }, ignored -> JOptionPane.showMessageDialog(this, "Đã đổi mật khẩu.", "Thành công", JOptionPane.INFORMATION_MESSAGE));
    }

    private void refreshAll() {
        runTask(() -> conn.withReconnect(conn::listAssignments), list -> {
            clockOffset = list.serverTime() - System.currentTimeMillis();
            AssignmentView prev = selectedAssignment();
            assignmentModel.setData(list.items());
            if (prev != null) {
                for (int i = 0; i < list.items().size(); i++) {
                    if (list.items().get(i).info().id().equals(prev.info().id())) {
                        assignmentTable.setRowSelectionInterval(i, i);
                        break;
                    }
                }
            }
            onAssignmentSelected();
        });
        runTask(() -> conn.withReconnect(conn::history), historyModel::setData);
    }

    private <T> void runTask(Callable<T> task, Consumer<T> onSuccess) {
        new SwingWorker<T, Void>() {
            @Override
            protected T doInBackground() throws Exception {
                return task.call();
            }

            @Override
            protected void done() {
                try {
                    onSuccess.accept(get());
                } catch (ExecutionException ex) {
                    if (ex.getCause() instanceof ServerException se) showError(se.getMessage());
                    else connectionLost(ex.getCause());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }

    private void connectionLost(Throwable ex) {
        if (lost) return;
        lost = true;
        conn.close();
        JOptionPane.showMessageDialog(this, "Mất kết nối tới server: " + LoginFrame.friendlyError(ex, false)
                + "\nVui lòng đăng nhập lại.", "Lỗi kết nối", JOptionPane.ERROR_MESSAGE);
        dispose();
        new LoginFrame().setVisible(true);
    }

    private void showError(String msg) {
        JOptionPane.showMessageDialog(this, msg, "Lỗi", JOptionPane.ERROR_MESSAGE);
    }

    static String remaining(long millis) {
        if (millis <= 0) return "Đã hết hạn";
        long minutes = millis / 60_000;
        long days = minutes / (60 * 24);
        long hours = (minutes / 60) % 24;
        long mins = minutes % 60;
        if (days > 0) return days + " ngày " + hours + " giờ";
        if (hours > 0) return hours + " giờ " + mins + " phút";
        return Math.max(mins, 1) + " phút";
    }

    // ===================== Bảng bài tập =====================
    private class AssignmentModel extends AbstractTableModel {
        private final String[] cols = {"Mã", "Tên bài tập", "Hạn nộp", "Còn lại", "Định dạng", "Tối đa", "Trạng thái"};
        private List<AssignmentView> data = List.of();

        void setData(List<AssignmentView> d) {
            data = d;
            fireTableDataChanged();
        }

        void tick() {
            if (!data.isEmpty()) fireTableRowsUpdated(0, data.size() - 1);
        }

        AssignmentView get(int row) {
            return data.get(row);
        }

        @Override public int getRowCount() { return data.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }

        @Override
        public Object getValueAt(int row, int col) {
            AssignmentView v = data.get(row);
            AssignmentInfo a = v.info();
            return switch (col) {
                case 0 -> a.id();
                case 1 -> a.title();
                case 2 -> TIME_FMT.format(Instant.ofEpochMilli(a.deadline()));
                case 3 -> remaining(a.deadline() - serverNow());
                case 4 -> String.join(", ", a.extensions());
                case 5 -> FileRules.formatSize(a.maxBytes());
                case 6 -> v.submissions() > 0 ? "Đã nộp (" + v.submissions() + " lần)" : "Chưa nộp";
                default -> "";
            };
        }
    }

    private class AssignmentRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean sel, boolean focus, int row, int col) {
            super.getTableCellRendererComponent(t, value, sel, focus, row, col);
            if (!sel) {
                AssignmentView v = assignmentModel.get(t.convertRowIndexToModel(row));
                if (col == 6 && v.submissions() > 0) setForeground(GREEN);
                else if (v.info().isOverdue(serverNow())) setForeground(RED);
                else setForeground(t.getForeground());
            }
            return this;
        }
    }

    // ===================== Bảng lịch sử =====================
    private static class HistoryModel extends AbstractTableModel {
        private final String[] cols = {"Mã biên nhận", "Bài tập", "Lần", "Tên tệp", "Kích thước", "Thời gian nộp", "SHA-256"};
        private List<SubmissionRecord> data = List.of();

        void setData(List<SubmissionRecord> d) {
            data = d;
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return data.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }

        @Override
        public Object getValueAt(int row, int col) {
            SubmissionRecord r = data.get(row);
            return switch (col) {
                case 0 -> r.receiptId();
                case 1 -> r.assignmentId();
                case 2 -> r.version();
                case 3 -> r.fileName();
                case 4 -> FileRules.formatSize(r.size());
                case 5 -> TIME_SEC_FMT.format(Instant.ofEpochMilli(r.time()));
                case 6 -> r.sha256();
                default -> "";
            };
        }
    }
}
