package com.rtrlink.android;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Bluetooth Classic (SPP / RFCOMM) link to an ELM327 adapter, and the worker thread that runs
 * every OBD command off the UI. The adapter must be paired in the phone's Bluetooth settings first,
 * the same as pairing it to a computer. All work is read-only diagnostics plus a confirmed clear.
 */
final class ObdConnection implements ElmObd.Link {
    private static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private BluetoothSocket socket;
    private InputStream in;
    private OutputStream out;
    private volatile boolean open;
    private ElmObd elm;

    interface Done<T> { void run(T result, String error); }

    boolean isOpen() { return open; }
    ElmObd elm() { return elm; }

    /** Opens the socket and runs the ELM init on the worker thread. */
    void open(BluetoothDevice device, android.os.Handler main, Done<Boolean> done) {
        worker.execute(() -> {
            try {
                socket = device.createRfcommSocketToServiceRecord(SPP);
                socket.connect();
                in = socket.getInputStream();
                out = socket.getOutputStream();
                open = true;
                elm = new ElmObd(this);
                boolean ecu = elm.connect();
                main.post(() -> done.run(ecu, null));
            } catch (IOException | SecurityException e) {
                close();
                main.post(() -> done.run(false, friendly(e)));
            }
        });
    }

    /** Runs one piece of OBD work on the worker thread and posts the result back. */
    <T> void run(Job<T> job, android.os.Handler main, Done<T> done) {
        worker.execute(() -> {
            if (!open || elm == null) { main.post(() -> done.run(null, "Not connected")); return; }
            try {
                T result = job.run(elm);
                main.post(() -> done.run(result, null));
            } catch (IOException e) {
                main.post(() -> done.run(null, friendly(e)));
            }
        });
    }

    interface Job<T> { T run(ElmObd elm) throws IOException; }

    @Override public void writeLine(String command) throws IOException {
        if (out == null) throw new IOException("link closed");
        out.write((command + "\r").getBytes());
        out.flush();
    }

    @Override public String readUntilPrompt(long timeoutMs) throws IOException {
        if (in == null) throw new IOException("link closed");
        StringBuilder sb = new StringBuilder();
        long deadline = System.currentTimeMillis() + timeoutMs;
        byte[] buf = new byte[64];
        while (System.currentTimeMillis() < deadline) {
            if (in.available() > 0) {
                int n = in.read(buf);
                if (n > 0) {
                    for (int i = 0; i < n; i++) {
                        char c = (char) buf[i];
                        if (c == '>') return sb.toString();
                        sb.append(c);
                    }
                }
            } else {
                try { Thread.sleep(20); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        }
        return sb.toString(); // timed out; return what we have so callers can detect NO DATA / empty
    }

    void close() {
        open = false;
        try { if (socket != null) socket.close(); } catch (IOException ignored) { }
        socket = null; in = null; out = null; elm = null;
    }

    void shutdown() { close(); worker.shutdownNow(); }

    private static String friendly(Exception e) {
        String m = String.valueOf(e.getMessage());
        if (m.contains("socket might closed") || m.contains("read failed") || m.contains("Connection refused"))
            return "Could not reach the adapter. Turn the ignition on and make sure the ELM327 is paired and plugged in.";
        if (e instanceof SecurityException) return "Bluetooth permission is needed. Allow Nearby devices for RTR Link.";
        return "Connection problem: " + m;
    }
}
