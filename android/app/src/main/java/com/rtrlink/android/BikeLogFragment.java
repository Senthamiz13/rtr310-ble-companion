package com.rtrlink.android;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.text.format.Formatter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.List;

/** Records, marks and shares raw bike frames. */
public final class BikeLogFragment extends ScreenFragment {
    private static final String[] PARKED = {"Front brake pressed", "Rear brake pressed", "Clutch pulled", "Engine stop switch on", "Engine stop switch off",
            "Engine started", "Display brightness changed", "Ride mode changed", "Speed limit changed", "Other bike menu setting changed", "Lap timer started", "Lap completed", "Warning shown on display"};

    private TextView status, detail;

    @Override String title() { return "Bike data log"; }

    @Override void build(LinearLayout page) {
        LinearLayout top = ui.card(page);
        status = ui.text("", 17, Color.WHITE, true);
        top.addView(status);
        detail = ui.note(top, "");
        ui.toggle(top, "Record while connected", "Saves every frame the bike sends, plus GPS speed if location is allowed. Your position, calls and messages are never saved, and the chassis number is hidden. Files stay on this phone until you share them.",
                settings.on(AppSettings.RECORD_FRAMES), on -> {
                    settings.set(AppSettings.RECORD_FRAMES, on);
                    BikeBleService b = bike();
                    if (b != null) b.refreshRecorder();
                });

        ui.section(page, "MARK WHAT YOU DO");
        LinearLayout marks = ui.card(page);
        ui.note(marks, "Only with the bike standing still. Tap a line, then do that action within 3 seconds and hold it for 2 seconds.");
        for (String mark : PARKED) {
            Button b = ui.button(marks, mark, v -> mark(mark));
            b.setTextSize(14);
        }
        EditText own = ui.input(marks, "Your own note", "");
        ui.button(marks, "Add note", v -> { if (mark(own.getText().toString())) own.setText(""); });

        ui.section(page, "RECORDINGS");
        LinearLayout list = ui.card(page);
        BikeBleService bike = bike();
        List<File> files = bike == null ? Collections.emptyList() : bike.recorder().files();
        if (files.isEmpty()) ui.note(list, "Nothing recorded yet. Connect the bike.");
        else {
            ui.button(list, "Share the newest", v -> share(files.subList(0, 1)));
            if (files.size() > 1) ui.button(list, "Share all " + files.size(), v -> share(files));
            for (File f : files) {
                TextView row = ui.text(Ui.dateTime(f.lastModified()) + "  ·  " + Formatter.formatShortFileSize(requireContext(), f.length()), 14, Color.WHITE, true);
                row.setPadding(0, ui.dp(10), 0, 0);
                list.addView(row);
                ui.note(list, "Tap to share, hold to delete");
                row.setOnClickListener(v -> share(Collections.singletonList(f)));
                row.setOnLongClickListener(v -> { confirmDelete(f); return true; });
            }
            ui.note(list, "The newest " + FrameRecorder.KEEP_FILES + " are kept.");
        }
    }

    @Override void refresh() {
        BikeBleService b = bike();
        if (b == null) { status.setText("Starting…"); return; }
        FrameRecorder r = b.recorder();
        long s = r.seconds(System.currentTimeMillis());
        status.setText(r.isRecording() ? "●  Recording" : "Not recording");
        status.setTextColor(r.isRecording() ? Ui.LIME : Color.WHITE);
        detail.setText(r.isRecording() ? r.frames() + " frames in " + s / 60 + " min " + s % 60 + " s"
                : !r.problem().isEmpty() ? r.problem() : settings.on(AppSettings.RECORD_FRAMES) ? "Starts when the bike connects." : "Switch recording on below.");
    }

    private boolean mark(String note) {
        BikeBleService b = bike();
        if (b != null && AlertsEngine.number(b.getTelemetry(), "speedKph", 0) > 3) { toast("Stop the bike first"); return false; }
        boolean saved = b != null && b.recorder().mark(note, System.currentTimeMillis());
        toast(saved ? "Now: " + note : note.trim().isEmpty() ? "Type a note first" : "Not recording. Connect the bike first");
        return saved;
    }

    private void share(List<File> files) {
        BikeBleService b = bike();
        if (b == null) return;
        try {
            File folder = new File(requireContext().getCacheDir(), "share");
            if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("no space");
            File zip = new File(folder, "rtr_link_bike_frames.zip");
            b.recorder().zip(files, zip);
            Uri uri = FileProvider.getUriForFile(requireContext(), requireContext().getPackageName() + ".files", zip);
            Intent send = new Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            send.setClipData(ClipData.newRawUri("Bike frames", uri));
            startActivity(Intent.createChooser(send, "Share bike frames"));
        } catch (IOException | RuntimeException e) { toast("Could not share: " + e.getMessage()); }
    }

    private void confirmDelete(File f) {
        BikeBleService b = bike();
        if (b != null && f.equals(b.recorder().current())) { toast("This one is still recording"); return; }
        new AlertDialog.Builder(requireContext()).setTitle("Delete this recording?").setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (d, w) -> { f.delete(); rebuild(); }).show();
    }
}
