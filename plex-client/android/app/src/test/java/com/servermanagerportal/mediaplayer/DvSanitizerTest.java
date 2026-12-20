package com.servermanagerportal.mediaplayer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import org.junit.Test;

public class DvSanitizerTest {
    /** A 4-byte length-prefixed NAL: header for [type], then [body]. */
    private static byte[] nal(int type, int... body) {
        byte[] n = new byte[2 + body.length];
        n[0] = (byte) (type << 1);
        n[1] = 1;
        for (int i = 0; i < body.length; i++) n[2 + i] = (byte) body[i];
        byte[] out = new byte[4 + n.length];
        out[3] = (byte) n.length;
        System.arraycopy(n, 0, out, 4, n.length);
        return out;
    }

    private static byte[] join(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) o.write(p, 0, p.length);
        return o.toByteArray();
    }

    private static byte[] run(byte[] in, boolean dv, boolean hdr10Plus) {
        ByteBuffer b = ByteBuffer.allocate(in.length + 8);
        b.put(in);
        b.flip();
        DvSanitizer.strip(b, 4, dv, hdr10Plus);
        byte[] out = new byte[b.remaining()];
        b.get(out);
        return out;
    }

    @Test
    public void stripsRpuAndEnhancementLayerKeepsVideo() {
        byte[] slice = nal(1, 9, 9, 9);
        byte[] sample = join(nal(35, 1), slice, nal(62, 5, 5), nal(63, 7));
        assertArrayEquals(join(nal(35, 1), slice), run(sample, true, false));
    }

    @Test
    public void leavesSampleAloneWhenNothingToStrip() {
        byte[] sample = join(nal(32, 1), nal(1, 2, 3));
        ByteBuffer b = ByteBuffer.wrap(sample.clone());
        assertFalse(DvSanitizer.strip(b, 4, true, true));
        assertEquals(sample.length, b.remaining());
    }

    @Test
    public void stripsHdr10PlusSeiButKeepsOtherSei() {
        byte[] plus = nal(39, 4, 8, 0xB5, 0x00, 0x3C, 0x00, 0x01, 0x04, 0x01);
        byte[] other = nal(39, 5, 4, 1, 2, 3, 4);
        byte[] slice = nal(1, 1);
        assertArrayEquals(join(other, slice), run(join(plus, other, slice), false, true));
        assertTrue(DvSanitizer.isHdr10PlusSei(plus, 4, plus.length - 4));
        assertFalse(DvSanitizer.isHdr10PlusSei(other, 4, other.length - 4));
    }

    @Test
    public void malformedSampleIsUntouched() {
        byte[] bad = {0, 0, 0, 50, 1, 2, 3};
        ByteBuffer b = ByteBuffer.wrap(bad.clone());
        assertFalse(DvSanitizer.strip(b, 4, true, true));
        assertEquals(bad.length, b.remaining());
    }

    @Test
    public void lengthSizeComesFromHvcc() {
        byte[] hvcc = new byte[23];
        hvcc[21] = 3;
        assertEquals(4, DvSanitizer.lengthSizeFromHvcc(hvcc));
        hvcc[21] = 1;
        assertEquals(2, DvSanitizer.lengthSizeFromHvcc(hvcc));
        assertEquals(4, DvSanitizer.lengthSizeFromHvcc(null));
    }
}
