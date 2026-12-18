package com.monindo.protocol.bacnet.anomaly;

import com.monindo.protocol.bacnet.support.AnomalyReports;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * The anomaly report lines that the library logs while a test runs. Tests of the client and the server use it
 * through the test-jar: its API holds no type of {@code java.util.logging}.
 */
public final class AnomalyLog implements AutoCloseable {

    private final Logger logger = Logger.getLogger(AnomalyReports.LOGGER);
    private final List<String> lines = new CopyOnWriteArrayList<>();
    private final boolean parentHandlers;
    private final Handler handler = new Handler() {
        @Override
        public void publish(LogRecord record) {
            lines.add(record.getMessage());
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };

    private AnomalyLog() {
        parentHandlers = logger.getUseParentHandlers();
        logger.setUseParentHandlers(false);
        logger.addHandler(handler);
    }

    /** Starts to keep the lines; {@link #close()} stops. */
    public static AnomalyLog capture() {
        return new AnomalyLog();
    }

    /** The lines logged so far. */
    public List<String> lines() {
        return List.copyOf(lines);
    }

    /** The line number {@code index}, waiting up to 5 s for it. */
    public String line(int index) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (lines.size() <= index && System.nanoTime() < end) {
            Thread.sleep(10);
        }
        if (lines.size() <= index) {
            throw new AssertionError("no anomaly report line " + index + "; lines: " + lines);
        }
        return lines.get(index);
    }

    /** The report of line number {@code index}, checked by the strict validator. */
    public AnomalyReport report(int index) throws InterruptedException {
        return parse(line(index));
    }

    /** The report of a logged line, checked by the strict validator. */
    public static AnomalyReport parse(String line) {
        int start = line.indexOf("{\"schema\"");
        if (start < 0) {
            throw new AssertionError("not a report line: " + line);
        }
        return AnomalyReport.parse(line.substring(start), false);
    }

    @Override
    public void close() {
        logger.removeHandler(handler);
        logger.setUseParentHandlers(parentHandlers);
    }
}
