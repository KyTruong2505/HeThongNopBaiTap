package client;

import common.Protocol;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.prefs.Preferences;

/** Màn hình đăng nhập: nhập (hoặc tự tìm) địa chỉ server, mã sinh viên, mật khẩu. */
public class LoginFrame extends JFrame {
    private final Preferences prefs = Preferences.userNodeForPackage(LoginFrame.class);
    private final JTextField hostField = new JTextField(prefs.get("host", "127.0.0.1"), 15);
    private final JTextField portField = new JTextField(prefs.get("port", String.valueOf(Protocol.DEFAULT_PORT)), 5);
    private final JCheckBox tlsBox = new JCheckBox("Mã hóa TLS", prefs.getBoolean("tls", true));
    private final JTextField userField = new JTextField(prefs.get("user", ""), 15);
    private final JPasswordField passField = new JPasswordField(15);
    private final JButton findButton = new JButton("Tìm server trong LAN");
    private final JButton loginButton = new JButton("Đăng nhập");
    private final JLabel status = new JLabel(" ");

    public LoginFrame() {
        super("Nộp bài tập - Đăng nhập");
        setDefaultCloseOperation(EXIT_ON_CLOSE);

        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(BorderFactory.createEmptyBorder(16, 20, 16, 20));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 4);
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;

        JLabel title = new JLabel("HỆ THỐNG NỘP BÀI TẬP");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 18f));
        c.gridx = 0; c.gridy = 0; c.gridwidth = 3;
        p.add(title, c);

        c.gridwidth = 1;
        c.gridy = 1; c.gridx = 0; p.add(new JLabel("Server (IP):"), c);
        c.gridx = 1; p.add(hostField, c);
        c.gridx = 2; p.add(portField, c);

        c.gridy = 2; c.gridx = 1; p.add(findButton, c);
        c.gridx = 2; p.add(tlsBox, c);

        c.gridy = 3; c.gridx = 0; p.add(new JLabel("Mã sinh viên:"), c);
        c.gridx = 1; c.gridwidth = 2; p.add(userField, c);

        c.gridwidth = 1;
        c.gridy = 4; c.gridx = 0; p.add(new JLabel("Mật khẩu:"), c);
        c.gridx = 1; c.gridwidth = 2; p.add(passField, c);

        c.gridy = 5; c.gridx = 1; c.gridwidth = 2; p.add(loginButton, c);
        c.gridy = 6; c.gridx = 0; c.gridwidth = 3; p.add(status, c);

        setContentPane(p);
        getRootPane().setDefaultButton(loginButton);
        findButton.addActionListener(e -> discover());
        loginButton.addActionListener(e -> login());
        pack();
        setResizable(false);
        setLocationRelativeTo(null);
    }

    private void setBusy(boolean busy, String msg) {
        findButton.setEnabled(!busy);
        loginButton.setEnabled(!busy);
        status.setText(msg);
    }

    private void discover() {
        setBusy(true, "Đang tìm server trong mạng LAN...");
        new SwingWorker<List<ServerDiscovery.Found>, Void>() {
            @Override
            protected List<ServerDiscovery.Found> doInBackground() throws IOException {
                return ServerDiscovery.discover(1500);
            }

            @Override
            protected void done() {
                setBusy(false, " ");
                try {
                    List<ServerDiscovery.Found> list = get();
                    if (list.isEmpty()) {
                        status.setText("Không tìm thấy server. Hãy nhập IP do giảng viên cung cấp.");
                        return;
                    }
                    ServerDiscovery.Found chosen = list.size() == 1 ? list.get(0)
                            : (ServerDiscovery.Found) JOptionPane.showInputDialog(LoginFrame.this,
                                "Chọn server:", "Tìm thấy " + list.size() + " server",
                                JOptionPane.QUESTION_MESSAGE, null, list.toArray(), list.get(0));
                    if (chosen != null) {
                        hostField.setText(chosen.host());
                        portField.setText(String.valueOf(chosen.port()));
                        tlsBox.setSelected(chosen.tls());
                        status.setText("Đã tìm thấy: " + chosen);
                    }
                } catch (InterruptedException | ExecutionException ex) {
                    status.setText("Lỗi khi tìm server: " + rootMessage(ex));
                }
            }
        }.execute();
    }

    private void login() {
        String host = hostField.getText().strip();
        String user = userField.getText().strip();
        String pass = new String(passField.getPassword());
        boolean tls = tlsBox.isSelected();
        int port;
        try {
            port = Integer.parseInt(portField.getText().strip());
        } catch (NumberFormatException e) {
            status.setText("Cổng không hợp lệ");
            return;
        }
        if (host.isEmpty() || user.isEmpty() || pass.isEmpty()) {
            status.setText("Vui lòng nhập đầy đủ server, mã sinh viên và mật khẩu");
            return;
        }
        setBusy(true, "Đang kết nối tới " + host + ":" + port + (tls ? " (TLS)..." : "..."));
        new SwingWorker<Object[], Void>() {
            @Override
            protected Object[] doInBackground() throws Exception {
                ServerConnection conn = new ServerConnection(host, port, tls, new CertificatePins());
                try {
                    String fullName = conn.login(user, pass);
                    return new Object[]{conn, fullName};
                } catch (Exception e) {
                    conn.close();
                    throw e;
                }
            }

            @Override
            protected void done() {
                setBusy(false, " ");
                try {
                    Object[] r = get();
                    prefs.put("host", host);
                    prefs.put("port", String.valueOf(port));
                    prefs.putBoolean("tls", tls);
                    prefs.put("user", user);
                    new MainFrame((ServerConnection) r[0], user, (String) r[1]).setVisible(true);
                    dispose();
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause();
                    if (cause instanceof ServerException) {
                        status.setText(cause.getMessage());
                        passField.setText("");
                        passField.requestFocusInWindow();
                    } else {
                        status.setText("<html>" + friendlyError(cause, !tls) + "</html>");
                        pack();
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }

    /** Diễn giải lỗi mạng thành câu dễ hiểu cho sinh viên. */
    static String friendlyError(Throwable t, boolean maybeNeedsTls) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof ConnectException)
                return "Không kết nối được: server chưa chạy, sai IP/cổng, hoặc bị tường lửa chặn.";
            if (c instanceof UnknownHostException) return "Không tìm thấy máy " + c.getMessage();
            if (c instanceof NoRouteToHostException) return "Không có đường tới server (khác mạng LAN?)";
            if (c instanceof SocketTimeoutException) return "Hết thời gian chờ server phản hồi.";
            if (maybeNeedsTls && (c instanceof EOFException || c instanceof SocketException))
                return "Server đóng kết nối. Nếu server đang bật TLS, hãy chọn \"Mã hóa TLS\".";
        }
        return t.getMessage() != null ? t.getMessage() : rootMessage(t);
    }

    static String rootMessage(Throwable t) {
        while (t.getCause() != null) t = t.getCause();
        return t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
    }
}
