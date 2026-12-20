package com.servermanagerportal.mediaplayer;

import java.nio.ByteBuffer;

/**
 * Takes Dolby Vision and HDR10+ data out of a length-prefixed HEVC sample, as Plezy does: the
 * Dolby Vision RPU (NAL 62) and enhancement layer (NAL 63) when a file plays as plain HEVC
 * (HDR10 base layer), and the HDR10+ SEI when a Dolby Vision decoder plays it (the two fight over
 * the picture otherwise).
 */
final class DvSanitizer {
    private DvSanitizer() {}

    /**
     * Removes the wanted NAL units from the sample in place.
     * [dvLayers]: NAL 62 and 63. [hdr10Plus]: the T.35 SEI of HDR10+ (NAL 39 / 40).
     * Returns true when the sample changed; anything unexpected leaves it untouched.
     */
    static boolean strip(ByteBuffer data, int lengthSize, boolean dvLayers, boolean hdr10Plus) {
        if (data == null || data.isReadOnly() || lengthSize < 1 || lengthSize > 4) return false;
        int start = data.position();
        int size = data.limit() - start;
        if (size <= lengthSize) return false;
        byte[] in = new byte[size];
        data.get(in);
        data.position(start);
        int outLen = stripInto(in, size, lengthSize, dvLayers, hdr10Plus);
        if (outLen < 0 || outLen == size) return false;
        data.position(start);
        data.put(in, 0, outLen);
        data.position(start);
        data.limit(start + outLen);
        return true;
    }

    /** Compacts [in] to the kept NAL units; returns the new length, or -1 when the sample is not well formed. */
    static int stripInto(byte[] in, int size, int lengthSize, boolean dvLayers, boolean hdr10Plus) {
        int pos = 0;
        int out = 0;
        boolean dropped = false;
        while (pos < size) {
            if (pos + lengthSize > size) return -1;
            int len = 0;
            for (int i = 0; i < lengthSize; i++) len = (len << 8) | (in[pos + i] & 0xFF);
            int nalStart = pos + lengthSize;
            if (len < 2 || nalStart + len > size) return -1;
            int type = (in[nalStart] >> 1) & 0x3F;
            boolean drop = (dvLayers && (type == 62 || type == 63))
                || (hdr10Plus && (type == 39 || type == 40) && isHdr10PlusSei(in, nalStart, len));
            if (drop) {
                dropped = true;
            } else {
                if (out != pos) System.arraycopy(in, pos, in, out, lengthSize + len);
                out += lengthSize + len;
            }
            pos = nalStart + len;
        }
        return dropped ? out : size;
    }

    /** SEI message type 4 (ITU-T T.35) from country 0xB5, provider 0x003C: the HDR10+ dynamic metadata. */
    static boolean isHdr10PlusSei(byte[] b, int nal, int len) {
        int p = nal + 2;
        int end = nal + len;
        if (p >= end || (b[p] & 0xFF) != 4) return false;
        p++;
        // payload size: runs of 0xFF then a last byte
        while (p < end && (b[p] & 0xFF) == 0xFF) p++;
        p++;
        return p + 2 < end && (b[p] & 0xFF) == 0xB5 && (b[p + 1] & 0xFF) == 0x00 && (b[p + 2] & 0xFF) == 0x3C;
    }

    /** The NAL length size from the hvcC record (first initialization data), 4 when it is not there. */
    static int lengthSizeFromHvcc(byte[] hvcc) {
        if (hvcc == null || hvcc.length < 22) return 4;
        int n = (hvcc[21] & 3) + 1;
        return n < 1 || n > 4 ? 4 : n;
    }
}
