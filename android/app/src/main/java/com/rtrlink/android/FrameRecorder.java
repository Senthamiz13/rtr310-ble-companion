package com.rtrlink.android;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Records every frame the bike sends, for working out unknown bytes. One text file per connection:
 * milliseconds since the start, a type, and a value. No Android classes, so it can be unit tested.
 *   RX  frame as hex, exactly as received      TX  name of a frame the phone sent, without its content
 *   MK  a note tapped by the rider             GS  GPS speed in km/h, never the position
 * Frames that identify the bike or hold a password are written without their content.
 */
final class FrameRecorder {
    static final int KEEP_FILES = 10;
    static final long MAX_BYTES = 40L * 1024 * 1024; // more than 8 hours of riding
    private static final long FLUSH_MS = 3000;

    private final File folder;
    private Writer writer;
    private File file;
    private long startedAt, lastFlush, bytes;
    private int frames;
    private String problem = "";

    FrameRecorder(File folder) { this.folder = folder; }

    synchronized void start(String about, long now) {
        if (writer != null) return;
        problem = "";
        try {
            if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("folder not available");
            for (File old : newestFirst(KEEP_FILES - 1)) old.delete();
            file = new File(folder, "bike_frames_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date(now)) + ".txt");
            writer = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file, true), StandardCharsets.UTF_8));
            startedAt = lastFlush = now;
            bytes = file.length();
            frames = 0;
            line("# RTR Link bike frames, format 1");
            line("# started " + new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(new Date(now)));
            line("# " + about.replace('\n', ' '));
            writer.flush();
        } catch (IOException e) { fail(e); }
    }

    synchronized void frame(byte[] raw, long now) {
        if (writer == null || raw.length < 2) return;
        frames++;
        write(now, "RX", isPrivate(raw) ? BikeProtocol.hex(raw, 0, 2).replace(" ", "") + " HIDDEN len=" + raw.length : BikeProtocol.hex(raw).replace(" ", ""));
    }

    synchronized void sent(String label, long now) { write(now, "TX", label); }
    synchronized void gpsSpeed(float kph, long now) { write(now, "GS", String.format(Locale.US, "%.1f", kph)); }

    /** Notes are saved at once, so the newest ones survive if the app is closed. */
    synchronized boolean mark(String note, long now) {
        String clean = note.replaceAll("\\s+", " ").trim();
        if (writer == null || clean.isEmpty()) return false;
        write(now, "MK", clean);
        flush(now);
        return writer != null;
    }

    synchronized void stop() {
        if (writer == null) return;
        try { writer.close(); } catch (IOException e) { problem = String.valueOf(e.getMessage()); }
        writer = null;
    }

    synchronized boolean isRecording() { return writer != null; }
    synchronized int frames() { return frames; }
    synchronized long seconds(long now) { return writer == null ? 0 : (now - startedAt) / 1000; }
    synchronized String problem() { return problem; }
    synchronized void clearProblem() { problem = ""; }
    synchronized File current() { return writer == null ? null : file; }

    /** Newest recording first. */
    synchronized List<File> files() { return newestFirst(0); }

    /** Copies recordings into one zip. The file being recorded is included up to now. */
    synchronized void zip(List<File> recordings, File target) throws IOException {
        if (writer != null) writer.flush();
        byte[] buffer = new byte[16 * 1024];
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(target))) {
            for (File f : recordings) {
                out.putNextEntry(new ZipEntry(f.getName()));
                try (InputStream in = new FileInputStream(f)) { for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n); }
                out.closeEntry();
            }
        }
    }

    /** 0x7D chassis number, 0x42 fixed identity, 0x29 Wi-Fi password on other TVS bikes. */
    static boolean isPrivate(byte[] raw) {
        int id = raw[1] & 0xFF;
        return (raw[0] == 0x5A && (id == 0x7D || id == 0x29)) || (raw[0] == 0x5B && id == 0x42);
    }

    private List<File> newestFirst(int skip) {
        File[] all = folder.listFiles((dir, name) -> name.startsWith("bike_frames_") && name.endsWith(".txt"));
        if (all == null) return new ArrayList<>();
        Arrays.sort(all, (a, b) -> b.getName().compareTo(a.getName()));
        return new ArrayList<>(Arrays.asList(all).subList(Math.min(skip, all.length), all.length));
    }

    private void write(long now, String type, String value) {
        if (writer == null) return;
        try {
            line((now - startedAt) + " " + type + " " + value);
            if (now - lastFlush >= FLUSH_MS) flush(now);
            if (bytes >= MAX_BYTES) { problem = "This recording reached its size limit"; stop(); }
        } catch (IOException e) { fail(e); }
    }

    private void line(String text) throws IOException { writer.write(text); writer.write('\n'); bytes += text.length() + 1; }

    private void flush(long now) {
        try { writer.flush(); lastFlush = now; } catch (IOException e) { fail(e); }
    }

    private void fail(IOException e) {
        problem = "Recording stopped: " + e.getMessage();
        try { if (writer != null) writer.close(); } catch (IOException ignored) { }
        writer = null;
    }
}
