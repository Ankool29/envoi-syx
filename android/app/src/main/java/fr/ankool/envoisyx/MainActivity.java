package fr.ankool.envoisyx;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.graphics.Typeface;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final String ACTION_PERM = "fr.ankool.envoisyx.USB_PERMISSION";
    private static final int REQ_FILE = 1;
    private static final int OXI_VENDOR = 0x28E9;

    private UsbManager usb;
    private UsbDevice dev;
    private UsbDeviceConnection conn;
    private UsbInterface intf;
    private UsbEndpoint epOut, epIn;
    private final List<byte[]> msgs = new ArrayList<>();
    private volatile boolean running, stopReq, reading;

    private TextView devText, fileText, statusText, countText, logText;
    private Button btnFind, btnFile, btnSend, btnStop;
    private EditText delayEdit;
    private CheckBox ok1, ok2;
    private ProgressBar bar;
    private ScrollView logScroll;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final StringBuilder logBuf = new StringBuilder();

    private final BroadcastReceiver rx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (ACTION_PERM.equals(a)) {
                if (dev != null && usb.hasPermission(dev)) { log("Autorisation USB accordée."); connect(); }
                else log("Autorisation USB refusée.");
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(a)) {
                log("Appareil USB débranché (ou en train de redémarrer).");
                if (!running) { closeConn(); devText.setText("Aucun appareil connecté"); refresh(); }
            } else if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(a)) {
                log("Appareil USB branché. Touche « Chercher l'OXI ».");
            }
        }
    };

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView text(String s, float size, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(6), 0, dp(6));
        return t;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        usb = (UsbManager) getSystemService(Context.USB_SERVICE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(18), dp(18), dp(18));

        root.addView(text("Envoi de firmware .syx", 26, true));
        root.addView(text("Envoie un fichier .syx à l'OXI One MKII en USB, même en mode mise à jour.", 15, false));

        root.addView(text("1. Appareil", 19, true));
        devText = text("Aucun appareil connecté", 15, false);
        root.addView(devText);
        btnFind = button("Chercher l'OXI", v -> find());
        root.addView(btnFind);

        root.addView(text("2. Fichier .syx", 19, true));
        fileText = text("Aucun fichier choisi", 15, false);
        root.addView(fileText);
        btnFile = button("Choisir le fichier", v -> pickFile());
        root.addView(btnFile);

        root.addView(text("3. Envoi", 19, true));
        root.addView(text("Pause entre deux messages (ms). En cas d'échec, essaie 60 ou 100.", 14, false));
        delayEdit = new EditText(this);
        delayEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        delayEdit.setText("30");
        root.addView(delayEdit);
        ok1 = new CheckBox(this);
        ok1.setText("Projets sauvegardés, OXI chargé et en mode mise à jour (MUTE au démarrage).");
        ok1.setOnCheckedChangeListener((c, x) -> refresh());
        root.addView(ok1);
        ok2 = new CheckBox(this);
        ok2.setText("Je ne touche ni au câble ni à l'écran pendant l'envoi.");
        ok2.setOnCheckedChangeListener((c, x) -> refresh());
        root.addView(ok2);
        LinearLayout row = new LinearLayout(this);
        btnSend = button("Envoyer", v -> send());
        btnStop = button("Arrêter", v -> stopReq = true);
        row.addView(btnSend, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        row.addView(btnStop, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        root.addView(row);

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(24));
        lp.topMargin = dp(12);
        root.addView(bar, lp);
        statusText = text("En attente", 16, true);
        root.addView(statusText);
        countText = text("0 / 0 messages", 14, false);
        root.addView(countText);

        logText = new TextView(this);
        logText.setTypeface(Typeface.MONOSPACE);
        logText.setTextSize(12);
        logText.setTextIsSelectable(true);
        logScroll = new ScrollView(this);
        logScroll.addView(logText);
        root.addView(logScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(260)));

        ScrollView page = new ScrollView(this);
        page.addView(root);
        setContentView(page);

        IntentFilter f = new IntentFilter(ACTION_PERM);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(rx, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(rx, f);

        refresh();
        log("Prêt. Version " + BuildConfig.VERSION_NAME + ".");
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        try { unregisterReceiver(rx); } catch (Exception ignored) {}
        closeConn();
    }

    private void refresh() {
        boolean ready = conn != null && !msgs.isEmpty() && ok1.isChecked() && ok2.isChecked() && !running;
        btnSend.setEnabled(ready);
        btnStop.setEnabled(running);
        btnFind.setEnabled(!running);
        btnFile.setEnabled(!running);
        delayEdit.setEnabled(!running);
    }

    private void log(String s) {
        String line = "[" + new SimpleDateFormat("HH:mm:ss", Locale.FRANCE).format(new Date()) + "] " + s + "\n";
        ui.post(() -> {
            logBuf.append(line);
            logText.setText(logBuf);
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        });
    }

    private void status(String s) { ui.post(() -> statusText.setText(s)); }

    private void progress(int n) {
        int total = msgs.size();
        ui.post(() -> {
            bar.setProgress(total == 0 ? 0 : (int) ((long) n * 1000 / total));
            countText.setText(n + " / " + total + " messages" + (total == 0 ? "" : " (" + (n * 100 / total) + " %)"));
        });
    }

    // ---------- USB ----------

    private static boolean isMidiStreaming(UsbInterface i) {
        return i.getInterfaceClass() == UsbConstants.USB_CLASS_AUDIO && i.getInterfaceSubclass() == 3;
    }

    private static UsbEndpoint bulk(UsbInterface i, int dir) {
        for (int k = 0; k < i.getEndpointCount(); k++) {
            UsbEndpoint e = i.getEndpoint(k);
            if (e.getDirection() == dir && e.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) return e;
        }
        return null;
    }

    private static boolean hasMidiOut(UsbDevice d) {
        for (int k = 0; k < d.getInterfaceCount(); k++) {
            UsbInterface i = d.getInterface(k);
            if (isMidiStreaming(i) && bulk(i, UsbConstants.USB_DIR_OUT) != null) return true;
        }
        return false;
    }

    private void find() {
        closeConn();
        dev = null;
        UsbDevice other = null;
        for (UsbDevice d : usb.getDeviceList().values()) {
            if (!hasMidiOut(d)) continue;
            if (d.getVendorId() == OXI_VENDOR) { dev = d; break; }
            if (other == null) other = d;
        }
        if (dev == null) dev = other;
        if (dev == null) {
            devText.setText("Aucun appareil MIDI USB trouvé. Vérifie le câble et le mode USB Device de l'OXI.");
            log("Aucun appareil MIDI USB trouvé.");
            refresh();
            return;
        }
        devText.setText("Trouvé : " + name(dev));
        if (usb.hasPermission(dev)) { connect(); return; }
        Intent pi = new Intent(ACTION_PERM).setPackage(getPackageName());
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        usb.requestPermission(dev, PendingIntent.getBroadcast(this, 0, pi, flags));
        log("Demande d'autorisation USB…");
    }

    private String name(UsbDevice d) {
        String n = d.getProductName();
        return (n != null ? n : "Appareil USB") + String.format(" (%04X:%04X)", d.getVendorId(), d.getProductId());
    }

    private void connect() {
        if (dev == null) return;
        intf = null; epOut = null; epIn = null;
        for (int k = 0; k < dev.getInterfaceCount(); k++) {
            UsbInterface i = dev.getInterface(k);
            if (isMidiStreaming(i) && bulk(i, UsbConstants.USB_DIR_OUT) != null) {
                intf = i;
                epOut = bulk(i, UsbConstants.USB_DIR_OUT);
                epIn = bulk(i, UsbConstants.USB_DIR_IN);
                break;
            }
        }
        if (intf == null) { log("Pas d'interface MIDI USB sur cet appareil."); return; }
        conn = usb.openDevice(dev);
        if (conn == null) { log("Impossible d'ouvrir l'appareil."); return; }
        if (!conn.claimInterface(intf, true)) {
            log("Impossible de prendre la main sur l'interface MIDI.");
            conn.close(); conn = null; refresh();
            return;
        }
        devText.setText("Connecté : " + name(dev));
        log("Connecté à " + name(dev) + ", interface " + intf.getId()
                + ", sortie 0x" + Integer.toHexString(epOut.getAddress())
                + (epIn != null ? ", entrée 0x" + Integer.toHexString(epIn.getAddress()) : "")
                + ", paquets de " + epOut.getMaxPacketSize() + " o.");
        startReader();
        refresh();
    }

    private void startReader() {
        if (epIn == null) return;
        reading = true;
        final UsbDeviceConnection c = conn;
        final UsbEndpoint in = epIn;
        new Thread(() -> {
            Sysex.Decoder dec = new Sysex.Decoder();
            byte[] buf = new byte[Math.max(64, in.getMaxPacketSize())];
            while (reading && c == conn) {
                int n = c.bulkTransfer(in, buf, buf.length, 250);
                if (n > 0) for (byte[] s : dec.feed(buf, n))
                    log("Reçu de l'OXI (" + s.length + " o) : " + Sysex.hex(s, 16));
            }
        }, "lecture-usb").start();
    }

    private void closeConn() {
        reading = false;
        if (conn != null) {
            try { if (intf != null) conn.releaseInterface(intf); } catch (Exception ignored) {}
            try { conn.close(); } catch (Exception ignored) {}
        }
        conn = null;
    }

    // ---------- Fichier ----------

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_FILE);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_FILE || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            byte[] all = o.toByteArray();
            Sysex.Parsed p = Sysex.parse(all);
            msgs.clear();
            msgs.addAll(p.messages);
            String fname = displayName(uri);
            StringBuilder s = new StringBuilder();
            s.append(fname).append("\n")
             .append(all.length).append(" octets, ").append(p.messages.size()).append(" messages SysEx, plus gros : ")
             .append(p.biggest).append(" octets");
            if (!p.messages.isEmpty()) s.append("\nDébut : ").append(Sysex.hex(p.messages.get(0), 8));
            if (p.messages.isEmpty()) s.append("\n⚠ Aucun message SysEx : fichier invalide.");
            if (p.unterminated) s.append("\n⚠ Un message ne se termine pas par F7 : fichier peut-être incomplet.");
            if (p.stray > 0) s.append("\n").append(p.stray).append(" octets hors SysEx seront ignorés.");
            if (fname.toLowerCase(Locale.ROOT).contains("beta")) s.append("\n⚠ Version BETA (test).");
            fileText.setText(s);
            log("Fichier « " + fname + " » : " + p.messages.size() + " messages.");
            progress(0);
        } catch (IOException e) {
            log("Lecture du fichier impossible : " + e.getMessage());
        }
        refresh();
    }

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {}
        return "fichier.syx";
    }

    // ---------- Envoi ----------

    private void send() {
        if (conn == null || msgs.isEmpty()) return;
        int d;
        try { d = Math.max(0, Math.min(1000, Integer.parseInt(delayEdit.getText().toString().trim()))); }
        catch (NumberFormatException e) { d = 30; }
        final int delay = d;
        final UsbDeviceConnection c = conn;
        final UsbEndpoint out = epOut;
        running = true;
        stopReq = false;
        refresh();
        status("Envoi en cours… ne touche à rien");
        log("Envoi de " + msgs.size() + " messages, pause " + delay + " ms.");
        new Thread(() -> {
            long t0 = System.currentTimeMillis();
            int done = 0;
            String err = null;
            try {
                int max = Math.max(4, out.getMaxPacketSize() / 4 * 4);
                for (byte[] m : msgs) {
                    if (stopReq) break;
                    byte[] pk = Sysex.toUsbMidi(m);
                    for (int off = 0; off < pk.length; off += max) {
                        int len = Math.min(max, pk.length - off);
                        int n = c.bulkTransfer(out, pk, off, len, 3000);
                        if (n != len) throw new IOException("transfert USB échoué (" + n + ") au message " + (done + 1));
                    }
                    done++;
                    if (done % 5 == 0 || done == msgs.size()) progress(done);
                    if (delay > 0) Thread.sleep(delay);
                }
                Thread.sleep(1500);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final int n = done;
            final String e = err;
            final boolean stopped = stopReq;
            final String secs = String.format(Locale.FRANCE, "%.1f", (System.currentTimeMillis() - t0) / 1000.0);
            ui.post(() -> {
                progress(n);
                if (e != null) {
                    log("Erreur : " + e);
                    statusText.setText("Échec. Rallume l'OXI en mode mise à jour et recommence.");
                } else if (stopped) {
                    log("Arrêté après " + n + " messages.");
                    statusText.setText("Arrêté. Recommence l'envoi depuis le début.");
                } else {
                    log("Terminé : " + n + " messages en " + secs + " s.");
                    statusText.setText("Envoyé. Attends que l'OXI redémarre seul.");
                }
                running = false;
                refresh();
            });
        }, "envoi-usb").start();
    }
}
