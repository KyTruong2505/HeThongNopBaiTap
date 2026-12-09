package common;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/** Biên nhận của một lần nộp bài (server trả về cho client và ghi vào nhật ký). */
public record SubmissionRecord(String receiptId, String studentId, String assignmentId,
                               String fileName, String storedPath, long size,
                               String sha256, long time, int version) {

    public void writeTo(DataOutputStream out) throws IOException {
        out.writeUTF(receiptId);
        out.writeUTF(studentId);
        out.writeUTF(assignmentId);
        out.writeUTF(fileName);
        out.writeUTF(storedPath);
        out.writeLong(size);
        out.writeUTF(sha256);
        out.writeLong(time);
        out.writeInt(version);
    }

    public static SubmissionRecord readFrom(DataInputStream in) throws IOException {
        return new SubmissionRecord(in.readUTF(), in.readUTF(), in.readUTF(), in.readUTF(),
                in.readUTF(), in.readLong(), in.readUTF(), in.readLong(), in.readInt());
    }

    /** Một dòng trong tệp nhật ký (các trường đã được làm sạch nên không chứa '|'). */
    public String toLogLine() {
        return String.join("|", receiptId, studentId, assignmentId, fileName, storedPath,
                Long.toString(size), sha256, Long.toString(time), Integer.toString(version));
    }

    public static SubmissionRecord fromLogLine(String line) {
        String[] p = line.split("\\|", -1);
        if (p.length != 9) throw new IllegalArgumentException("Dòng nhật ký sai định dạng: " + line);
        return new SubmissionRecord(p[0], p[1], p[2], p[3], p[4], Long.parseLong(p[5]),
                p[6], Long.parseLong(p[7]), Integer.parseInt(p[8]));
    }
}
