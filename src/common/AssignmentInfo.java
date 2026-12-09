package common;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Thông tin một bài tập: hạn nộp, định dạng cho phép, dung lượng tối đa. */
public record AssignmentInfo(String id, String title, String description,
                             long deadline, List<String> extensions, long maxBytes) {

    public AssignmentInfo {
        extensions = List.copyOf(extensions);
    }

    public boolean isExtensionAllowed(String fileName) {
        return extensions.contains(FileRules.extensionOf(fileName));
    }

    public boolean isOverdue(long now) {
        return now > deadline;
    }

    public void writeTo(DataOutputStream out) throws IOException {
        out.writeUTF(id);
        out.writeUTF(title);
        out.writeUTF(description);
        out.writeLong(deadline);
        out.writeInt(extensions.size());
        for (String e : extensions) out.writeUTF(e);
        out.writeLong(maxBytes);
    }

    public static AssignmentInfo readFrom(DataInputStream in) throws IOException {
        String id = in.readUTF();
        String title = in.readUTF();
        String desc = in.readUTF();
        long deadline = in.readLong();
        int n = in.readInt();
        if (n < 0 || n > 1000) throw new IOException("Dữ liệu bài tập không hợp lệ");
        List<String> exts = new ArrayList<>(n);
        for (int i = 0; i < n; i++) exts.add(in.readUTF());
        long max = in.readLong();
        return new AssignmentInfo(id, title, desc, deadline, exts, max);
    }
}
