package id.naufal.tellotouch.video;

/** SPS dimensions for decoding and remuxing. Malformed/unbounded bitstreams are rejected. */
public final class H264Size {
    public record Size(int width, int height) { }
    public static Size read(byte[] nal) {
        try {
            int start = nal[2] == 1 ? 3 : 4;
            byte[] rbsp = new byte[nal.length]; int n = 0, zeros = 0;
            for (int i = start + 1; i < nal.length; i++) {
                int b = nal[i] & 255;
                if (zeros >= 2 && b == 3) { zeros = 0; continue; }
                rbsp[n++] = nal[i]; zeros = b == 0 ? zeros + 1 : 0;
            }
            Bits bits = new Bits(rbsp, n); int profile = bits.u(8); bits.u(8); bits.u(8); bits.ue();
            int chroma = 1, separate = 0;
            if (profile == 100 || profile == 110 || profile == 122 || profile == 244 || profile == 44 || profile == 83 || profile == 86 || profile == 118 || profile == 128 || profile == 138 || profile == 139 || profile == 134 || profile == 135) {
                chroma = bits.ue(); if (chroma > 3) return null;
                if (chroma == 3) separate = bits.u(1);
                bits.ue(); bits.ue(); bits.u(1);
                if (bits.u(1) != 0) for (int i = 0; i < (chroma != 3 ? 8 : 12); i++) if (bits.u(1) != 0) {
                    int last = 8, next = 8;
                    for (int j = 0; j < (i < 6 ? 16 : 64); j++) { if (next != 0) next = (last + bits.se() + 256) % 256; last = next == 0 ? last : next; }
                }
            }
            bits.ue(); int order = bits.ue();
            if (order == 0) bits.ue();
            else if (order == 1) { bits.u(1); bits.se(); bits.se(); int cycle = bits.ue(); if (cycle > 255) return null; for (int i = 0; i < cycle; i++) bits.se(); }
            else if (order > 2) return null;
            bits.ue(); bits.u(1); int width = (bits.ue() + 1) * 16, map = bits.ue() + 1;
            int frame = bits.u(1); if (frame == 0) bits.u(1); bits.u(1);
            int left = 0, right = 0, top = 0, bottom = 0;
            if (bits.u(1) != 0) { left = bits.ue(); right = bits.ue(); top = bits.ue(); bottom = bits.ue(); }
            int array = separate != 0 ? 0 : chroma;
            int subW = array == 1 || array == 2 ? 2 : 1, subH = array == 1 ? 2 : 1;
            int cropX = array == 0 ? 1 : subW, cropY = (array == 0 ? 1 : subH) * (2 - frame);
            width -= (left + right) * cropX; int height = map * 16 * (2 - frame) - (top + bottom) * cropY;
            return width > 0 && width <= 4096 && height > 0 && height <= 2160 ? new Size(width, height) : null;
        } catch (RuntimeException e) { return null; }
    }
    private static final class Bits {
        final byte[] bytes; final int length; int at;
        Bits(byte[] b, int length) { bytes = b; this.length = length * 8; }
        int u(int count) { if (count < 0 || count > 31 || at + count > length) throw new IllegalArgumentException(); int v = 0; for (int i = 0; i < count; i++, at++) v = (v << 1) | ((bytes[at / 8] >> (7 - at % 8)) & 1); return v; }
        int ue() { int zeros = 0; while (u(1) == 0) if (++zeros > 20) throw new IllegalArgumentException(); return (1 << zeros) - 1 + u(zeros); }
        int se() { int n = ue(); return (n & 1) == 0 ? -n / 2 : (n + 1) / 2; }
    }
}
