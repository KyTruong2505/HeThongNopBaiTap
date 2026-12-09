package server;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Ghi nhật ký ra console và tới các bộ nghe (giao diện server). */
final class Log {
    private Log() {}

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final List<Consumer<String>> LISTENERS = new CopyOnWriteArrayList<>();

    static void addListener(Consumer<String> listener) {
        LISTENERS.add(listener);
    }

    static void info(String msg) {
        emit(msg);
    }

    static void warn(String msg) {
        emit("CẢNH BÁO: " + msg);
    }

    private static synchronized void emit(String msg) {
        String line = "[" + LocalDateTime.now().format(FMT) + "] " + msg;
        System.out.println(line);
        for (Consumer<String> l : LISTENERS) l.accept(line);
    }
}
