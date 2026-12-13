package fr.ankool.envoisyx;

import static org.junit.Assert.*;

import java.util.List;
import org.junit.Test;

public class SysexTest {
    private static byte[] b(int... v) {
        byte[] r = new byte[v.length];
        for (int i = 0; i < v.length; i++) r[i] = (byte) v[i];
        return r;
    }

    @Test public void parseSepareLesMessages() {
        Sysex.Parsed p = Sysex.parse(b(0xF0, 1, 2, 0xF7, 0x00, 0xF0, 3, 0xF7));
        assertEquals(2, p.messages.size());
        assertEquals(1, p.stray);
        assertFalse(p.unterminated);
        assertArrayEquals(b(0xF0, 3, 0xF7), p.messages.get(1));
        assertEquals(4, p.biggest);
    }

    @Test public void parseDetecteMessageIncomplet() {
        Sysex.Parsed p = Sysex.parse(b(0xF0, 1, 2));
        assertTrue(p.unterminated);
        assertEquals(0, p.messages.size());
    }

    @Test public void encodageFinUnOctet() {
        assertArrayEquals(b(4, 0xF0, 1, 2, 5, 0xF7, 0, 0), Sysex.toUsbMidi(b(0xF0, 1, 2, 0xF7)));
    }

    @Test public void encodageFinDeuxOctets() {
        assertArrayEquals(b(4, 0xF0, 1, 2, 6, 3, 0xF7, 0), Sysex.toUsbMidi(b(0xF0, 1, 2, 3, 0xF7)));
    }

    @Test public void encodageFinTroisOctets() {
        assertArrayEquals(b(7, 0xF0, 1, 0xF7), Sysex.toUsbMidi(b(0xF0, 1, 0xF7)));
        assertArrayEquals(b(4, 0xF0, 1, 2, 7, 3, 4, 0xF7), Sysex.toUsbMidi(b(0xF0, 1, 2, 3, 4, 0xF7)));
    }

    @Test public void allerRetourEncodeurDecodeur() {
        byte[] m = new byte[200];
        m[0] = (byte) 0xF0;
        for (int i = 1; i < 199; i++) m[i] = (byte) (i & 0x7F);
        m[199] = (byte) 0xF7;
        byte[] pk = Sysex.toUsbMidi(m);
        List<byte[]> r = new Sysex.Decoder().feed(pk, pk.length);
        assertEquals(1, r.size());
        assertArrayEquals(m, r.get(0));
    }
}
