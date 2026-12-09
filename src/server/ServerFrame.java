package server;

import common.AssignmentInfo;
import common.FileRules;
import common.Protocol;
import common.SubmissionRecord;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Giao diện quản trị cho giảng viên, chạy cùng tiến trình server. */
final class ServerFrame extends JFrame {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")
            .withZone(ZoneId.systemDefault());
    private static final Color RED = new Color(0xB3261E);
    private static final Color GREEN = new Color(0x1B7F3B);
    private static final int MAX_LOG_LINES = 3000;

    private final ServerCore core;
    private final ServerContext ctx;

    private final JTextArea logArea = new JTextArea();
    private final DefaultListModel<String> onlineModel = new DefaultListModel<>();
    private final JLabel onlineLabel = new JLabel();

    private final JComboBox<AssignmentInfo> asgCombo = new JComboBox<>();
    private final JLabel summaryLabel = new JLabel(" ");
    private final StatusModel statusModel = new StatusModel();
    private final JTable statusTable = new JTable(statusModel);

    private final AssignmentModel asgModel = new AssignmentModel();
    private final JTable asgTable = new JTable(asgModel);

    private final StudentModel stuModel = new StudentModel();
    private final JTable stuTable = new JTable(stuModel);

    ServerFrame(ServerCore core) {
        super("Server nộp bài tập - cổng " + core.ctx.port + (core.ctx.tls ? " (TLS)" : " (không mã hóa)"));
        this.core = core;
        this.ctx = core.ctx;

        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                int n = ctx.sessions.size();
                if (JOptionPane.showConfirmDialog(ServerFrame.this,
                        "Tắt server?" + (n > 0 ? "\nĐang có " + n + " kết nối, các bài đang tải lên sẽ bị gián đoạn." : ""),
                        "Xác nhận", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
                    core.stop();
                    System.exit(0);
                }
            }
        });

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Tình hình nộp bài", buildStatusTab());
        tabs.addTab("Bài tập", buildAssignmentTab());
        tabs.addTab("Sinh viên", buildStudentTab());
        tabs.addTab("Nhật ký & kết nối", buildLogTab());

        add(buildInfoPanel(), BorderLayout.NORTH);
        add(tabs, BorderLayout.CENTER);

        Log.addListener(line -> SwingUtilities.invokeLater(() -> appendLog(line)));
        ctx.submissions.addListener(() -> SwingUtilities.invokeLater(this::refreshAfterSubmission));
        new Timer(2000, e -> refreshOnline()).start();

        refreshAssignments();
        refreshStudents();
        refreshOnline();
        appendLog("[--:--:--] Server đang chạy. Sinh viên kết nối tới một trong các địa chỉ LAN ở trên, cổng " + ctx.port + ".");

        setSize(1080, 720);
        setMinimumSize(new Dimension(820, 560));
        setLocationRelativeTo(null);
    }

    // ===================== Thông tin chung =====================

    private JPanel buildInfoPanel() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createEmptyBorder(8, 8, 0, 8),
                BorderFactory.createTitledBorder("Thông tin server")));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(2, 6, 2, 6);
        c.anchor = GridBagConstraints.WEST;
        int row = 0;

        addRow(p, c, row++, "Trạng thái:", new JLabel("Đang chạy  •  TCP " + ctx.port + "  •  UDP tìm server " + Protocol.DISCOVERY_PORT));
        JLabel enc = new JLabel(ctx.tls ? "TLS (chứng chỉ tự ký, client ghim vân tay)" : "KHÔNG mã hóa (đang chạy --no-tls)");
        enc.setForeground(ctx.tls ? GREEN : RED);
        addRow(p, c, row++, "Mã hóa:", enc);
        JLabel ips = new JLabel(String.join("     ", ServerCore.lanAddresses()));
        ips.setFont(ips.getFont().deriveFont(Font.BOLD));
        addRow(p, c, row++, "Địa chỉ LAN:", ips);
        if (ctx.tls) {
            JTextField fp = new JTextField(ctx.fingerprint);
            fp.setEditable(false);
            fp.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
            fp.setToolTipText("Sinh viên so sánh chuỗi này với vân tay hiện trên máy mình khi kết nối lần đầu");
            addRow(p, c, row++, "Vân tay TLS:", fp);
        }
        JSpinner limit = new JSpinner(new SpinnerNumberModel(ctx.maxKbps, 0, 1_000_000, 100));
        limit.addChangeListener(e -> {
            ctx.maxKbps = (Integer) limit.getValue();
            Log.info("Giới hạn tốc độ nhận: " + (ctx.maxKbps == 0 ? "không giới hạn" : ctx.maxKbps + " KB/s mỗi client"));
        });
        JPanel limitRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        limitRow.add(limit);
        limitRow.add(new JLabel("  KB/s mỗi client (0 = không giới hạn)"));
        addRow(p, c, row, "Giới hạn tốc độ:", limitRow);
        return p;
    }

    private static void addRow(JPanel p, GridBagConstraints c, int row, String label, JComponent value) {
        c.gridy = row;
        c.gridx = 0;
        c.weightx = 0;
        c.fill = GridBagConstraints.NONE;
        p.add(new JLabel(label), c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        p.add(value, c);
    }

    // ===================== Tab: Tình hình nộp bài =====================

    private JPanel buildStatusTab() {
        asgCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean sel, boolean focus) {
                super.getListCellRendererComponent(list, value, index, sel, focus);
                if (value instanceof AssignmentInfo a) setText(a.id() + " - " + a.title());
                return this;
            }
        });
        asgCombo.addActionListener(e -> refreshStatus());

        JButton refresh = new JButton("Làm mới");
        JButton openFile = new JButton("Mở bài nộp");
        JButton openFolder = new JButton("Mở thư mục");
        JButton export = new JButton("Xuất CSV...");
        refresh.addActionListener(e -> refreshStatus());
        openFile.addActionListener(e -> openSelectedSubmission());
        openFolder.addActionListener(e -> openSubmissionFolder());
        export.addActionListener(e -> exportCsv());

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        bar.add(new JLabel("Bài tập:"));
        bar.add(asgCombo);
        bar.add(refresh);
        bar.add(openFile);
        bar.add(openFolder);
        bar.add(export);

        summaryLabel.setBorder(BorderFactory.createEmptyBorder(6, 4, 6, 4));
        JPanel top = new JPanel(new BorderLayout());
        top.add(bar, BorderLayout.NORTH);
        top.add(summaryLabel, BorderLayout.SOUTH);

        statusTable.setRowHeight(22);
        statusTable.setAutoCreateRowSorter(true);
        statusTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        statusTable.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean focus, int row, int col) {
                super.getTableCellRendererComponent(t, v, sel, focus, row, col);
                if (!sel) {
                    StatusRow r = statusModel.rows.get(t.convertRowIndexToModel(row));
                    setForeground(col == 2 ? (r.count() > 0 ? GREEN : RED) : t.getForeground());
                }
                return this;
            }
        });
        int[] widths = {80, 170, 80, 60, 140, 220, 80, 160};
        for (int i = 0; i < widths.length; i++) statusTable.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        statusTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) openSelectedSubmission();
            }
        });

        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        panel.add(top, BorderLayout.NORTH);
        panel.add(new JScrollPane(statusTable), BorderLayout.CENTER);
        JLabel hint = new JLabel("Nhấp đúp vào một dòng để mở bài nộp mới nhất của sinh viên đó.");
        hint.setForeground(Color.GRAY);
        panel.add(hint, BorderLayout.SOUTH);
        return panel;
    }

    private void refreshStatus() {
        AssignmentInfo a = (AssignmentInfo) asgCombo.getSelectedItem();
        String selectedId = selectedStatusRow().map(StatusRow::studentId).orElse(null);
        if (a == null) {
            statusModel.set(List.of());
            summaryLabel.setText("Chưa có bài tập nào. Hãy thêm ở tab \"Bài tập\".");
            return;
        }
        List<StatusRow> rows = new ArrayList<>();
        for (UserStore.User u : ctx.users.list()) {
            rows.add(new StatusRow(u.id(), u.fullName(), ctx.submissions.countFor(u.id(), a.id()),
                    ctx.submissions.latestFor(u.id(), a.id()).orElse(null)));
        }
        for (String sid : ctx.submissions.studentsOf(a.id())) {   // đã nộp nhưng đã bị xóa khỏi danh sách
            if (ctx.users.get(sid) == null) {
                rows.add(new StatusRow(sid, "(không còn trong danh sách)", ctx.submissions.countFor(sid, a.id()),
                        ctx.submissions.latestFor(sid, a.id()).orElse(null)));
            }
        }
        statusModel.set(rows);

        long done = rows.stream().filter(r -> r.count() > 0).count();
        long left = a.deadline() - System.currentTimeMillis();
        summaryLabel.setText("<html><b>Đã nộp: " + done + "/" + rows.size() + " sinh viên</b>"
                + "  •  Hạn nộp: " + AssignmentStore.formatDeadline(a.deadline())
                + (left <= 0 ? " <font color='#B3261E'>(đã hết hạn)</font>" : " (còn " + remaining(left) + ")")
                + "  •  Định dạng: " + String.join(", ", a.extensions())
                + "  •  Tối đa: " + FileRules.formatSize(a.maxBytes()) + "</html>");

        if (selectedId != null) {
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i).studentId().equals(selectedId)) {
                    int view = statusTable.convertRowIndexToView(i);
                    statusTable.setRowSelectionInterval(view, view);
                    break;
                }
            }
        }
    }

    private Optional<StatusRow> selectedStatusRow() {
        int row = statusTable.getSelectedRow();
        return row < 0 ? Optional.empty() : Optional.of(statusModel.rows.get(statusTable.convertRowIndexToModel(row)));
    }

    private void openSelectedSubmission() {
        Optional<StatusRow> r = selectedStatusRow();
        if (r.isEmpty()) {
            info("Hãy chọn một sinh viên trong bảng.");
            return;
        }
        if (r.get().latest() == null) {
            info(r.get().fullName() + " chưa nộp bài này.");
            return;
        }
        open(ctx.submissions.resolve(r.get().latest().storedPath()));
    }

    private void openSubmissionFolder() {
        AssignmentInfo a = (AssignmentInfo) asgCombo.getSelectedItem();
        Path dir = ctx.submissions.root();
        if (a != null) {
            Path asgDir = dir.resolve(a.id());
            Optional<StatusRow> r = selectedStatusRow();
            if (r.isPresent() && Files.isDirectory(asgDir.resolve(r.get().studentId()))) dir = asgDir.resolve(r.get().studentId());
            else if (Files.isDirectory(asgDir)) dir = asgDir;
        }
        open(dir);
    }

    private void open(Path p) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(p.toFile());
            } else {
                info("Đường dẫn: " + p);
            }
        } catch (IOException | IllegalArgumentException e) {
            error("Không mở được " + p + ": " + e.getMessage());
        }
    }

    private void exportCsv() {
        AssignmentInfo a = (AssignmentInfo) asgCombo.getSelectedItem();
        if (a == null) return;
        JFileChooser fc = new JFileChooser();
        fc.setSelectedFile(new File(a.id() + "_tinh_hinh_nop_bai.csv"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path out = fc.getSelectedFile().toPath();
        try (Writer w = Files.newBufferedWriter(out, StandardCharsets.UTF_8)) {
            w.write('﻿'); // BOM để Excel đọc đúng tiếng Việt
            w.write(csv("MSSV", "Họ tên", "Trạng thái", "Số lần nộp", "Thời gian nộp cuối", "Tên tệp",
                    "Kích thước (byte)", "SHA-256", "Mã biên nhận", "Đường dẫn"));
            for (StatusRow r : statusModel.rows) {
                SubmissionRecord s = r.latest();
                w.write(csv(r.studentId(), r.fullName(), r.count() > 0 ? "Đã nộp" : "Chưa nộp", String.valueOf(r.count()),
                        s == null ? "" : TIME_FMT.format(Instant.ofEpochMilli(s.time())),
                        s == null ? "" : s.fileName(), s == null ? "" : String.valueOf(s.size()),
                        s == null ? "" : s.sha256(), s == null ? "" : s.receiptId(), s == null ? "" : s.storedPath()));
            }
            Log.info("Đã xuất danh sách nộp bài " + a.id() + " ra " + out);
            info("Đã xuất " + statusModel.rows.size() + " dòng ra:\n" + out);
        } catch (IOException e) {
            error("Không ghi được tệp: " + e.getMessage());
        }
    }

    private static String csv(String... fields) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < fields.length; i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(fields[i].replace("\"", "\"\"")).append('"');
        }
        return sb.append("\r\n").toString();
    }

    // ===================== Tab: Bài tập =====================

    private JPanel buildAssignmentTab() {
        asgTable.setRowHeight(22);
        asgTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        int[] widths = {60, 220, 120, 100, 70, 80, 300};
        for (int i = 0; i < widths.length; i++) asgTable.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        asgTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) editSelectedAssignment();
            }
        });

        JButton add = new JButton("Thêm bài tập...");
        JButton edit = new JButton("Sửa...");
        JButton delete = new JButton("Xóa");
        add.addActionListener(e -> editAssignment(null));
        edit.addActionListener(e -> editSelectedAssignment());
        delete.addActionListener(e -> deleteSelectedAssignment());

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        bar.add(add);
        bar.add(edit);
        bar.add(delete);

        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        panel.add(bar, BorderLayout.NORTH);
        panel.add(new JScrollPane(asgTable), BorderLayout.CENTER);
        return panel;
    }

    private AssignmentInfo selectedAssignment() {
        int row = asgTable.getSelectedRow();
        return row < 0 ? null : asgModel.rows.get(row);
    }

    private void editSelectedAssignment() {
        AssignmentInfo a = selectedAssignment();
        if (a == null) info("Hãy chọn một bài tập.");
        else editAssignment(a);
    }

    private void editAssignment(AssignmentInfo existing) {
        boolean isNew = existing == null;
        String defaultDeadline = LocalDateTime.now().plusDays(7).withHour(23).withMinute(59).format(AssignmentStore.DEADLINE_FMT);
        JTextField id = new JTextField(isNew ? "" : existing.id(), 10);
        id.setEditable(isNew);
        JTextField title = new JTextField(isNew ? "" : existing.title(), 30);
        JTextField deadline = new JTextField(isNew ? defaultDeadline : AssignmentStore.formatDeadline(existing.deadline()), 16);
        JTextField exts = new JTextField(isNew ? "pdf,docx" : String.join(",", existing.extensions()), 16);
        JTextField maxMb = new JTextField(isNew ? "10" : AssignmentStore.formatMB(existing.maxBytes()), 6);
        JTextArea desc = new JTextArea(isNew ? "" : existing.description(), 4, 30);
        desc.setLineWrap(true);
        desc.setWrapStyleWord(true);

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(3, 3, 3, 3);
        c.anchor = GridBagConstraints.WEST;
        addRow(form, c, 0, "Mã bài (vd: BT05):", id);
        addRow(form, c, 1, "Tên bài tập:", title);
        addRow(form, c, 2, "Hạn nộp (yyyy-MM-dd HH:mm):", deadline);
        addRow(form, c, 3, "Định dạng cho phép:", exts);
        addRow(form, c, 4, "Dung lượng tối đa (MB):", maxMb);
        addRow(form, c, 5, "Yêu cầu / mô tả:", new JScrollPane(desc));

        while (true) {
            int r = JOptionPane.showConfirmDialog(this, form, isNew ? "Thêm bài tập" : "Sửa bài tập " + existing.id(),
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (r != JOptionPane.OK_OPTION) return;
            try {
                AssignmentInfo a = AssignmentStore.create(id.getText(), title.getText(), deadline.getText(),
                        exts.getText(), maxMb.getText(), desc.getText());
                if (isNew && ctx.assignments.get(a.id()) != null)
                    throw new IllegalArgumentException("Mã bài " + a.id() + " đã tồn tại");
                ctx.assignments.upsert(a);
                Log.info((isNew ? "Thêm" : "Cập nhật") + " bài tập " + a.id() + " - " + a.title()
                        + " (hạn " + AssignmentStore.formatDeadline(a.deadline()) + ")");
                refreshAssignments();
                return;
            } catch (IllegalArgumentException e) {
                error(e.getMessage());
            } catch (IOException e) {
                error("Không lưu được assignments.txt: " + e.getMessage());
                return;
            }
        }
    }

    private void deleteSelectedAssignment() {
        AssignmentInfo a = selectedAssignment();
        if (a == null) {
            info("Hãy chọn một bài tập.");
            return;
        }
        int submitted = ctx.submissions.studentsOf(a.id()).size();
        String msg = "Xóa bài tập " + a.id() + " - " + a.title() + "?\nSinh viên sẽ không thấy và không nộp được bài này nữa."
                + (submitted > 0 ? "\n\n" + submitted + " sinh viên đã nộp; các tệp đã nộp vẫn được giữ nguyên trên ổ đĩa." : "");
        if (JOptionPane.showConfirmDialog(this, msg, "Xác nhận xóa", JOptionPane.YES_NO_OPTION,
                JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return;
        try {
            ctx.assignments.delete(a.id());
            Log.info("Xóa bài tập " + a.id());
            refreshAssignments();
        } catch (IOException e) {
            error("Không lưu được assignments.txt: " + e.getMessage());
        }
    }

    private void refreshAssignments() {
        List<AssignmentInfo> list = ctx.assignments.all();
        asgModel.set(list);
        AssignmentInfo prev = (AssignmentInfo) asgCombo.getSelectedItem();
        asgCombo.removeAllItems();
        for (AssignmentInfo a : list) asgCombo.addItem(a);
        if (prev != null) {
            for (AssignmentInfo a : list) {
                if (a.id().equals(prev.id())) {
                    asgCombo.setSelectedItem(a);
                    break;
                }
            }
        }
        refreshStatus();
    }

    // ===================== Tab: Sinh viên =====================

    private JPanel buildStudentTab() {
        stuTable.setRowHeight(22);
        stuTable.setAutoCreateRowSorter(true);
        stuTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);

        JButton add = new JButton("Thêm sinh viên...");
        JButton importCsv = new JButton("Nhập từ tệp CSV...");
        JButton reset = new JButton("Đặt lại mật khẩu...");
        JButton delete = new JButton("Xóa");
        add.addActionListener(e -> addStudent());
        importCsv.addActionListener(e -> importStudents());
        reset.addActionListener(e -> resetPassword());
        delete.addActionListener(e -> deleteStudent());

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        bar.add(add);
        bar.add(importCsv);
        bar.add(reset);
        bar.add(delete);

        JLabel hint = new JLabel("Tệp CSV: mỗi dòng  mssv,họ tên,mật khẩu  (UTF-8). Mật khẩu chỉ lưu dạng mã băm SHA-256.");
        hint.setForeground(Color.GRAY);

        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        panel.add(bar, BorderLayout.NORTH);
        panel.add(new JScrollPane(stuTable), BorderLayout.CENTER);
        panel.add(hint, BorderLayout.SOUTH);
        return panel;
    }

    private UserStore.User selectedStudent() {
        int row = stuTable.getSelectedRow();
        return row < 0 ? null : stuModel.rows.get(stuTable.convertRowIndexToModel(row));
    }

    private void addStudent() {
        JTextField id = new JTextField(12);
        JTextField name = new JTextField(24);
        JTextField pass = new JTextField(12);
        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(3, 3, 3, 3);
        c.anchor = GridBagConstraints.WEST;
        addRow(form, c, 0, "MSSV:", id);
        addRow(form, c, 1, "Họ tên:", name);
        addRow(form, c, 2, "Mật khẩu ban đầu:", pass);
        while (true) {
            if (JOptionPane.showConfirmDialog(this, form, "Thêm sinh viên", JOptionPane.OK_CANCEL_OPTION,
                    JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
            try {
                ctx.users.add(id.getText(), name.getText(), pass.getText());
                Log.info("Thêm sinh viên " + id.getText().strip() + " - " + name.getText().strip());
                refreshStudents();
                return;
            } catch (IllegalArgumentException e) {
                error(e.getMessage());
            } catch (IOException e) {
                error("Không lưu được users.txt: " + e.getMessage());
                return;
            }
        }
    }

    private void importStudents() {
        JFileChooser fc = new JFileChooser();
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        int added = 0;
        List<String> problems = new ArrayList<>();
        try {
            List<String> lines = Files.readAllLines(fc.getSelectedFile().toPath(), StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i).replace("﻿", "").strip();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] p = line.split("[,;\t]", 3);
                if (p.length < 3) {
                    problems.add("Dòng " + (i + 1) + ": thiếu cột");
                    continue;
                }
                String sid = p[0].strip().replace("\"", "");
                if (i == 0 && sid.equalsIgnoreCase("mssv")) continue; // dòng tiêu đề
                try {
                    ctx.users.add(sid, p[1].strip().replace("\"", ""), p[2].strip().replace("\"", ""));
                    added++;
                } catch (IllegalArgumentException e) {
                    problems.add("Dòng " + (i + 1) + " (" + sid + "): " + e.getMessage());
                }
            }
        } catch (IOException e) {
            error("Không đọc/ghi được tệp: " + e.getMessage());
            return;
        }
        Log.info("Nhập danh sách sinh viên: thêm " + added + ", bỏ qua " + problems.size());
        refreshStudents();
        String msg = "Đã thêm " + added + " sinh viên.";
        if (!problems.isEmpty()) {
            msg += "\nBỏ qua " + problems.size() + " dòng:\n" + String.join("\n", problems.subList(0, Math.min(15, problems.size())))
                    + (problems.size() > 15 ? "\n..." : "");
        }
        info(msg);
    }

    private void resetPassword() {
        UserStore.User u = selectedStudent();
        if (u == null) {
            info("Hãy chọn một sinh viên.");
            return;
        }
        String pass = JOptionPane.showInputDialog(this, "Mật khẩu mới cho " + u.id() + " - " + u.fullName() + ":");
        if (pass == null) return;
        try {
            ctx.users.resetPassword(u.id(), pass);
            Log.info("Đặt lại mật khẩu cho " + u.id());
            info("Đã đặt lại mật khẩu cho " + u.fullName() + ".");
        } catch (IllegalArgumentException e) {
            error(e.getMessage());
        } catch (IOException e) {
            error("Không lưu được users.txt: " + e.getMessage());
        }
    }

    private void deleteStudent() {
        UserStore.User u = selectedStudent();
        if (u == null) {
            info("Hãy chọn một sinh viên.");
            return;
        }
        if (JOptionPane.showConfirmDialog(this, "Xóa sinh viên " + u.id() + " - " + u.fullName()
                        + "?\nSinh viên này sẽ không đăng nhập được nữa. Các bài đã nộp vẫn được giữ.",
                "Xác nhận xóa", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return;
        try {
            ctx.users.delete(u.id());
            Log.info("Xóa sinh viên " + u.id());
            refreshStudents();
        } catch (IOException e) {
            error("Không lưu được users.txt: " + e.getMessage());
        }
    }

    private void refreshStudents() {
        stuModel.set(ctx.users.list());
        refreshStatus();
    }

    // ===================== Tab: Nhật ký & kết nối =====================

    private JPanel buildLogTab() {
        logArea.setEditable(false);
        logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JList<String> online = new JList<>(onlineModel);
        JPanel right = new JPanel(new BorderLayout(0, 4));
        right.add(onlineLabel, BorderLayout.NORTH);
        right.add(new JScrollPane(online), BorderLayout.CENTER);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(logArea), right);
        split.setResizeWeight(0.7);
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        panel.add(split, BorderLayout.CENTER);
        return panel;
    }

    private void appendLog(String line) {
        logArea.append(line + "\n");
        int extra = logArea.getLineCount() - MAX_LOG_LINES;
        if (extra > 0) {
            try {
                logArea.replaceRange("", 0, logArea.getLineEndOffset(extra - 1));
            } catch (Exception ignored) { }
        }
        logArea.setCaretPosition(logArea.getDocument().getLength());
    }

    private void refreshOnline() {
        List<String> now = ctx.sessions.stream().map(ClientHandler::describe).sorted().toList();
        List<String> old = new ArrayList<>();
        for (int i = 0; i < onlineModel.size(); i++) old.add(onlineModel.get(i));
        if (!now.equals(old)) {
            onlineModel.clear();
            now.forEach(onlineModel::addElement);
        }
        onlineLabel.setText("Đang kết nối: " + now.size());
    }

    private void refreshAfterSubmission() {
        refreshStatus();
        asgModel.fireTableDataChanged();
        stuModel.fireTableDataChanged();
    }

    // ===================== Tiện ích =====================

    private void info(String msg) {
        JOptionPane.showMessageDialog(this, msg, "Thông báo", JOptionPane.INFORMATION_MESSAGE);
    }

    private void error(String msg) {
        JOptionPane.showMessageDialog(this, msg, "Lỗi", JOptionPane.ERROR_MESSAGE);
    }

    private static String remaining(long millis) {
        long minutes = millis / 60_000;
        long days = minutes / (60 * 24);
        long hours = (minutes / 60) % 24;
        if (days > 0) return days + " ngày " + hours + " giờ";
        if (hours > 0) return hours + " giờ " + (minutes % 60) + " phút";
        return Math.max(1, minutes) + " phút";
    }

    // ===================== Mô hình bảng =====================

    private record StatusRow(String studentId, String fullName, int count, SubmissionRecord latest) {}

    private static final class StatusModel extends AbstractTableModel {
        private final String[] cols = {"MSSV", "Họ tên", "Trạng thái", "Số lần", "Nộp lần cuối", "Tên tệp", "Kích thước", "Mã biên nhận"};
        List<StatusRow> rows = List.of();

        void set(List<StatusRow> r) {
            rows = r;
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }

        @Override
        public Object getValueAt(int row, int col) {
            StatusRow r = rows.get(row);
            SubmissionRecord s = r.latest();
            return switch (col) {
                case 0 -> r.studentId();
                case 1 -> r.fullName();
                case 2 -> r.count() > 0 ? "Đã nộp" : "Chưa nộp";
                case 3 -> r.count();
                case 4 -> s == null ? "" : TIME_FMT.format(Instant.ofEpochMilli(s.time()));
                case 5 -> s == null ? "" : s.fileName();
                case 6 -> s == null ? "" : FileRules.formatSize(s.size());
                case 7 -> s == null ? "" : s.receiptId();
                default -> "";
            };
        }
    }

    private final class AssignmentModel extends AbstractTableModel {
        private final String[] cols = {"Mã", "Tên bài tập", "Hạn nộp", "Định dạng", "Tối đa", "Đã nộp", "Mô tả"};
        List<AssignmentInfo> rows = List.of();

        void set(List<AssignmentInfo> r) {
            rows = r;
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }

        @Override
        public Object getValueAt(int row, int col) {
            AssignmentInfo a = rows.get(row);
            return switch (col) {
                case 0 -> a.id();
                case 1 -> a.title();
                case 2 -> AssignmentStore.formatDeadline(a.deadline())
                        + (a.isOverdue(System.currentTimeMillis()) ? " (hết hạn)" : "");
                case 3 -> String.join(", ", a.extensions());
                case 4 -> FileRules.formatSize(a.maxBytes());
                case 5 -> ctx.submissions.studentsOf(a.id()).size() + "/" + ctx.users.count();
                case 6 -> a.description();
                default -> "";
            };
        }
    }

    private final class StudentModel extends AbstractTableModel {
        private final String[] cols = {"MSSV", "Họ tên", "Tổng số lần nộp"};
        List<UserStore.User> rows = List.of();

        void set(List<UserStore.User> r) {
            rows = r;
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }

        @Override
        public Object getValueAt(int row, int col) {
            UserStore.User u = rows.get(row);
            return switch (col) {
                case 0 -> u.id();
                case 1 -> u.fullName();
                case 2 -> ctx.submissions.countForStudent(u.id());
                default -> "";
            };
        }
    }
}
