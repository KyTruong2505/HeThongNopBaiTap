package server;

import common.HashUtil;
import common.Protocol;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Danh sách sinh viên, lưu trong data/users.txt. Mỗi dòng:  mssv|họ tên|sha256(mssv:matkhau)
 * Mọi thay đổi (thêm, xóa, đổi mật khẩu) được ghi lại ngay vào tệp.
 */
final class UserStore {
    record User(String id, String fullName, String passwordHash) {}

    private static final String HEADER = """
            # Danh sách sinh viên:  mssv|họ tên|sha256(mssv:matkhau)
            # Quản lý trên giao diện server, hoặc tạo dòng mới bằng:  java -jar dist/server.jar --hash <mssv> <matkhau>
            """;

    private final Path file;
    private volatile Map<String, User> users = Map.of();

    UserStore(Path file) throws IOException {
        this.file = file;
        reload();
    }

    synchronized void reload() throws IOException {
        Map<String, User> map = new TreeMap<>();
        int lineNo = 0;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            lineNo++;
            line = line.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] p = line.split("\\|");
            if (p.length != 3) {
                Log.warn(file.getFileName() + " dòng " + lineNo + " sai định dạng, bỏ qua");
                continue;
            }
            map.put(p[0].strip(), new User(p[0].strip(), p[1].strip(), p[2].strip().toLowerCase()));
        }
        users = Collections.unmodifiableMap(map);
    }

    /** @return thông tin sinh viên nếu đúng mật khẩu, ngược lại null. */
    User authenticate(String id, String password) {
        User u = users.get(id);
        String hash = HashUtil.hashPassword(id, password);
        String expected = u != null ? u.passwordHash() : HashUtil.hashPassword("", ""); // tránh lộ thông tin qua thời gian phản hồi
        boolean ok = MessageDigest.isEqual(hash.getBytes(StandardCharsets.US_ASCII),
                expected.getBytes(StandardCharsets.US_ASCII));
        return (u != null && ok) ? u : null;
    }

    User get(String id) {
        return users.get(id);
    }

    List<User> list() {
        return new ArrayList<>(users.values());
    }

    int count() {
        return users.size();
    }

    synchronized void add(String id, String fullName, String password) throws IOException {
        id = id.strip();
        fullName = fullName.strip();
        validateId(id);
        validateName(fullName);
        validatePassword(password);
        if (users.containsKey(id)) throw new IllegalArgumentException("MSSV " + id + " đã tồn tại");
        Map<String, User> m = new TreeMap<>(users);
        m.put(id, new User(id, fullName, HashUtil.hashPassword(id, password)));
        save(m);
    }

    synchronized void delete(String id) throws IOException {
        Map<String, User> m = new TreeMap<>(users);
        if (m.remove(id) != null) save(m);
    }

    synchronized void resetPassword(String id, String newPassword) throws IOException {
        User u = users.get(id);
        if (u == null) throw new IllegalArgumentException("Không có sinh viên " + id);
        validatePassword(newPassword);
        Map<String, User> m = new TreeMap<>(users);
        m.put(id, new User(id, u.fullName(), HashUtil.hashPassword(id, newPassword)));
        save(m);
    }

    synchronized void changePassword(String id, String oldPassword, String newPassword) throws IOException {
        if (authenticate(id, oldPassword) == null) throw new IllegalArgumentException("Mật khẩu cũ không đúng");
        if (oldPassword.equals(newPassword)) throw new IllegalArgumentException("Mật khẩu mới phải khác mật khẩu cũ");
        resetPassword(id, newPassword);
    }

    /** Ghi ra tệp tạm rồi thay thế, để tệp không bao giờ bị ghi dở. */
    private void save(Map<String, User> m) throws IOException {
        StringBuilder sb = new StringBuilder(HEADER);
        for (User u : m.values()) sb.append(u.id()).append('|').append(u.fullName()).append('|').append(u.passwordHash()).append('\n');
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, sb, StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        users = Collections.unmodifiableMap(m);
    }

    static void validateId(String id) {
        if (!id.matches("[A-Za-z0-9_.-]{1,32}"))
            throw new IllegalArgumentException("MSSV chỉ gồm chữ không dấu, số, '.', '_', '-' (tối đa 32 ký tự)");
    }

    static void validateName(String name) {
        if (name.isBlank() || name.length() > 100 || name.contains("|") || name.contains("\n"))
            throw new IllegalArgumentException("Họ tên không được để trống, tối đa 100 ký tự và không chứa '|'");
    }

    static void validatePassword(String password) {
        if (password == null || password.length() < Protocol.MIN_PASSWORD_LENGTH)
            throw new IllegalArgumentException("Mật khẩu phải có ít nhất " + Protocol.MIN_PASSWORD_LENGTH + " ký tự");
    }
}
