package fr.ankool.envoisyx;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Découpage d'un fichier .syx et encodage en paquets USB MIDI 1.0 (câble 0). */
public final class Sysex {
    private Sysex() {}

    public static final class Parsed {
        public final List<byte[]> messages = new ArrayList<>();
        public int stray;
        public boolean unterminated;
        public int biggest;
    }

    /** Extrait les messages F0 … F7 d'un fichier. */
    public static Parsed parse(byte[] d) {
        Parsed p = new Parsed();
        int i = 0;
        while (i < d.length) {
            if ((d[i] & 0xFF) != 0xF0) { p.stray++; i++; continue; }
            int j = i + 1;
            while (j < d.length && (d[j] & 0xFF) != 0xF7 && (d[j] & 0xFF) != 0xF0) j++;
            if (j >= d.length || (d[j] & 0xFF) != 0xF7) { p.unterminated = true; i = j; continue; }
            byte[] m = Arrays.copyOfRange(d, i, j + 1);
            p.messages.add(m);
            p.biggest = Math.max(p.biggest, m.length);
            i = j + 1;
        }
        return p;
    }

    /** Encode un message SysEx complet en paquets USB MIDI de 4 octets. */
    public static byte[] toUsbMidi(byte[] m) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(((m.length + 2) / 3) * 4);
        int i = 0;
        while (i < m.length) {
            int r = m.length - i;
            if (r > 3) {
                o.write(0x04); o.write(m[i]); o.write(m[i + 1]); o.write(m[i + 2]);
                i += 3;
            } else {
                o.write(r == 1 ? 0x05 : r == 2 ? 0x06 : 0x07);
                o.write(m[i]);
                o.write(r > 1 ? m[i + 1] : 0);
                o.write(r > 2 ? m[i + 2] : 0);
                i += r;
            }
        }
        return o.toByteArray();
    }

    /** Recompose les SysEx reçus en paquets USB MIDI. */
    public static final class Decoder {
        private final ByteArrayOutputStream buf = new ByteArrayOutputStream();

        public List<byte[]> feed(byte[] pk, int len) {
            List<byte[]> out = new ArrayList<>();
            for (int k = 0; k + 3 < len; k += 4) {
                int cin = pk[k] & 0x0F;
                int n = cin == 4 || cin == 7 ? 3 : cin == 5 ? 1 : cin == 6 ? 2 : 0;
                if (n == 0) continue;
                for (int j = 1; j <= n; j++) buf.write(pk[k + j]);
                if (cin != 4) { out.add(buf.toByteArray()); buf.reset(); }
            }
            return out;
        }
    }

    public static String hex(byte[] a, int max) {
        StringBuilder s = new StringBuilder();
        int n = Math.min(a.length, max);
        for (int i = 0; i < n; i++) {
            if (i > 0) s.append(' ');
            s.append(String.format("%02X", a[i] & 0xFF));
        }
        if (a.length > max) s.append(" …");
        return s.toString();
    }
}
