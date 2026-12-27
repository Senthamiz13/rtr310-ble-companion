package com.rtrlink.android;

import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OBD-II diagnostics for the engine ECU through an ELM327 on the bike's diagnostic connector.
 * Reads the full standard read-only surface — live values, engine-light/readiness status, battery
 * voltage, stored/pending/permanent fault codes, freeze frame and vehicle info — and can clear
 * codes after you confirm. It never reprograms the ECU or touches ABS, the cluster or TPMS pairing.
 */
public final class ObdFragment extends ScreenFragment {
    /** Bitmaps and PIDs shown elsewhere, not as their own live tile. */
    private static final List<String> SKIP = Arrays.asList("0100", "0120", "0140", "0160", "0101", "0113");

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, TextView> liveViews = new LinkedHashMap<>();
    private List<String> supported = new ArrayList<>();
    private LinearLayout liveCard;
    private TextView state, milLine, battLine;
    private boolean polling;

    @Override String title() { return "Engine OBD"; }

    private ObdConnection obd() { return main().obd(); }

    @Override void build(LinearLayout page) {
        liveViews.clear();
        LinearLayout warn = ui.card(page);
        warn.addView(ui.text("Before you connect", 15, Ui.ORANGE, true));
        ui.note(warn, "Use a proper RTR 310 diagnostic-adapter cable and a trusted ELM327, paired in the phone's Bluetooth settings. Park the bike, ignition on. Reading is safe; it changes nothing on the bike.");

        LinearLayout conn = ui.card(page);
        state = ui.text("", 15, Color.WHITE, true);
        conn.addView(state);
        if (!obd().isOpen()) ui.button(conn, "Connect to ELM327", v -> pickDevice());
        else ui.button(conn, "Disconnect", v -> { stopPolling(); obd().close(); rebuild(); });

        if (obd().isOpen()) {
            ui.section(page, "STATUS");
            LinearLayout status = ui.card(page);
            milLine = ui.text("Reading…", 15, Color.WHITE, true);
            status.addView(milLine);
            battLine = ui.note(status, "");

            ui.section(page, "LIVE ENGINE DATA");
            liveCard = ui.card(page);
            ui.note(liveCard, "Start the engine to see values change. These come straight from the engine ECU.");

            ui.section(page, "FAULT CODES");
            LinearLayout dtc = ui.card(page);
            ui.button(dtc, "Read fault codes (stored + pending + permanent)", v -> readCodes());
            ui.button(dtc, "Read freeze frame", v -> readFreeze());
            ui.button(dtc, "Clear fault codes…", v -> confirmClear());
            String saved = settings.text("obd_last_dtcs", "");
            if (!saved.isEmpty()) ui.note(dtc, "Last read " + Ui.dateTime(settings.longNumber("obd_last_dtcs_at", 0)) + ":\n" + saved);

            ui.section(page, "VEHICLE INFO");
            ui.button(ui.card(page), "Read VIN, calibration ID, CVN, ECU name", v -> readInfo());
            startPolling();
        }
        refreshState();
    }

    private void refreshState() {
        if (state == null) return;
        String proto = obd().isOpen() && obd().elm() != null && !obd().elm().protocol().isEmpty() ? "  ·  protocol " + obd().elm().protocol() : "";
        state.setText(obd().isOpen() ? "Connected" + proto : "Not connected");
    }

    // ---------------------------------------------------------------- connect

    private void pickDevice() {
        BluetoothManager bm = (BluetoothManager) requireContext().getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter ad = bm == null ? null : bm.getAdapter();
        if (ad == null || !ad.isEnabled()) { toast("Turn on Bluetooth first"); return; }
        List<BluetoothDevice> devices;
        try { devices = new ArrayList<>(ad.getBondedDevices()); }
        catch (SecurityException e) { main().askFor(android.Manifest.permission.BLUETOOTH_CONNECT); return; }
        if (devices.isEmpty()) { toast("Pair the ELM327 in the phone's Bluetooth settings first"); return; }
        String[] names = new String[devices.size()];
        for (int i = 0; i < devices.size(); i++) {
            String n;
            try { n = devices.get(i).getName(); } catch (SecurityException e) { n = null; }
            names[i] = (n == null ? "Device" : n) + "\n" + devices.get(i).getAddress();
        }
        new AlertDialog.Builder(requireContext()).setTitle("Choose the ELM327")
                .setItems(names, (d, i) -> connect(devices.get(i)))
                .setNegativeButton("Cancel", null).show();
    }

    private void connect(BluetoothDevice device) {
        toast("Connecting…");
        obd().open(device, main, (ecu, error) -> {
            if (getActivity() == null) return;
            if (error != null) { toast(error); return; }
            if (!ecu) toast("Adapter connected, but the engine ECU did not answer. Turn the ignition on.");
            rebuild();
        });
    }

    // ---------------------------------------------------------------- live polling

    private void startPolling() {
        if (polling) return;
        polling = true;
        obd().run(elm -> { supported = elm.scanSupported(); return null; }, main, (r, e) -> pollOnce());
    }

    private void stopPolling() { polling = false; }

    private void pollOnce() {
        if (!polling || getActivity() == null || !obd().isOpen()) { polling = false; return; }
        obd().run(elm -> {
            Map<String, String> out = new LinkedHashMap<>();
            out.put("_mil", elm.readMonitorStatus());
            out.put("_batt", elm.readVoltage());
            for (String key : supported) {
                if (SKIP.contains(key)) continue;
                String v = elm.readLive(key);
                if (v != null) out.put(key, v);
            }
            return out;
        }, main, (values, error) -> {
            if (values != null) showLive(values);
            if (polling && obd().isOpen()) main.postDelayed(this::pollOnce, 300);
            else polling = false;
        });
    }

    private void showLive(Map<String, String> values) {
        if (milLine != null && values.containsKey("_mil")) milLine.setText(values.get("_mil"));
        if (battLine != null) battLine.setText("Battery at the connector: " + values.getOrDefault("_batt", "—"));
        if (liveCard == null) return;
        for (Map.Entry<String, String> e : values.entrySet()) {
            if (e.getKey().startsWith("_")) continue;
            TextView v = liveViews.get(e.getKey());
            if (v == null) {
                v = ui.field(liveCard, ObdPids.name(e.getKey()), e.getValue());
                liveViews.put(e.getKey(), v);
            } else v.setText(e.getValue());
        }
    }

    // ---------------------------------------------------------------- codes

    private void readCodes() {
        toast("Reading…");
        obd().run(elm -> {
            List<ElmObd.Dtc> all = new ArrayList<>();
            for (ElmObd.Dtc d : elm.readDtcs(0)) all.add(d);
            for (ElmObd.Dtc d : elm.readDtcs(1)) all.add(new ElmObd.Dtc(d.code + " (pending)", d.description));
            for (ElmObd.Dtc d : elm.readDtcs(2)) all.add(new ElmObd.Dtc(d.code + " (permanent)", d.description));
            return all;
        }, main, (codes, error) -> {
            if (error != null) { toast(error); return; }
            StringBuilder sb = new StringBuilder();
            for (ElmObd.Dtc d : codes) sb.append(d.code).append(" — ").append(d.description).append("\n");
            String text = codes.isEmpty() ? "No fault codes." : sb.toString().trim();
            settings.set("obd_last_dtcs", text);
            settings.set("obd_last_dtcs_at", System.currentTimeMillis());
            new AlertDialog.Builder(requireContext()).setTitle("Fault codes").setMessage(text)
                    .setPositiveButton("OK", (d, w) -> rebuild()).show();
        });
    }

    private void readFreeze() {
        toast("Reading…");
        obd().run(ElmObd::readFreezeFrame, main, (info, error) -> {
            if (error != null) { toast(error); return; }
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : info.entrySet()) sb.append(e.getKey()).append(": ").append(e.getValue()).append("\n");
            new AlertDialog.Builder(requireContext()).setTitle("Freeze frame")
                    .setMessage(sb.length() == 0 ? "No freeze frame stored." : sb.toString().trim())
                    .setPositiveButton("OK", null).show();
        });
    }

    private void confirmClear() {
        new AlertDialog.Builder(requireContext()).setTitle("Clear fault codes?")
                .setMessage("This clears stored codes and the freeze frame, and turns the engine light off. If the fault is still there, the code and light will return. Permanent codes stay until the ECU re-checks the repair. Read and note the codes first.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear", (d, w) -> obd().run(ElmObd::clearDtcs, main, (ok, error) ->
                        toast(error != null ? error : Boolean.TRUE.equals(ok) ? "Cleared. Codes return if the fault remains." : "The ECU did not confirm the clear."))).show();
    }

    private void readInfo() {
        toast("Reading…");
        obd().run(elm -> {
            Map<String, String> m = new LinkedHashMap<>();
            m.put("VIN", elm.readVin());
            m.put("Calibration ID", elm.readText("0904"));
            m.put("CVN", elm.readCvn());
            m.put("ECU name", elm.readText("090A"));
            return m;
        }, main, (info, error) -> {
            if (error != null) { toast(error); return; }
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : info.entrySet()) sb.append(e.getKey()).append(": ").append(e.getValue().isEmpty() ? "—" : e.getValue()).append("\n");
            new AlertDialog.Builder(requireContext()).setTitle("Vehicle information").setMessage(sb.toString().trim()).setPositiveButton("OK", null).show();
        });
    }

    @Override public void onPause() { stopPolling(); super.onPause(); }
    @Override public void onResume() { super.onResume(); if (obd().isOpen() && !polling) startPolling(); }
}
