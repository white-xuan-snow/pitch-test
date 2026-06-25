package com.echovale.dsp.audio;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * {@link PcmConverters} 的 TDD 测试（普通 JVM，无需设备）。
 *
 * <p>覆盖 16-bit 有符号小端 PCM 与 float[-1,1] 的互转、立体声降混、越界钳位与往返误差。
 */
public class PcmConvertersTest {

    /** short → 小端两字节 {低, 高}。 */
    private static byte[] le(short s) {
        return new byte[]{(byte) (s & 0xFF), (byte) ((s >> 8) & 0xFF)};
    }

    @Test
    public void pcm16ToFloat_maxPositiveDecodesToApproxOne() {
        // 32767 = 0x7FFF → 小端 {0xFF, 0x7F}
        byte[] pcm = le((short) 32767);
        float[] out = new float[1];
        PcmConverters.pcm16ToFloat(pcm, 0, 1, 1, out);
        assertTrue("32767 解码应≈1.0", out[0] >= 0.9999 && out[0] <= 1.0);
    }

    @Test
    public void pcm16ToFloat_minNegativeDecodesToMinusOne() {
        // -32768 = 0x8000 → 小端 {0x00, 0x80}
        byte[] pcm = le((short) -32768);
        float[] out = new float[1];
        PcmConverters.pcm16ToFloat(pcm, 0, 1, 1, out);
        assertTrue("-32768 解码应≈-1.0", out[0] >= -1.0 && out[0] <= -0.9999);
    }

    @Test
    public void pcm16ToFloat_stereoDownmixesToAverage() {
        // 左 +0.5(short 16384) 右 -0.5(short -16384) → 降混均值 ≈ 0
        byte[] pcm = new byte[4];
        byte[] l = le((short) 16384);
        byte[] r = le((short) -16384);
        pcm[0] = l[0]; pcm[1] = l[1];
        pcm[2] = r[0]; pcm[3] = r[1];
        float[] out = new float[1];
        PcmConverters.pcm16ToFloat(pcm, 0, 1, 2, out);
        assertTrue("立体声降混为均值≈0", Math.abs(out[0]) < 1e-4);
    }

    @Test
    public void pcm16ToFloat_writesExactFrameCount() {
        // frames=10/channels=1，out 长 11 预填哨兵 999f，应只写前 10 个
        byte[] pcm = new byte[20];
        float[] out = new float[11];
        for (int i = 0; i < 11; i++) {
            out[i] = 999f;
        }
        PcmConverters.pcm16ToFloat(pcm, 0, 10, 1, out);
        assertEquals("第 11 个(索引10)不应被写", 999f, out[10], 0);
        assertTrue("第 1 个(索引0)应被写为 0.0", out[0] == 0f);
    }

    @Test
    public void floatToPcm16_clampsOverflow() {
        float[] in = {2.0f, -2.0f};
        byte[] out = new byte[4];
        PcmConverters.floatToPcm16(in, 0, 2, out);
        // 2.0 钳到 32767 → {0xFF,0x7F}；-2.0 钳到 -32768 → {0x00,0x80}
        assertEquals("2.0 低字节", (byte) 0xFF, out[0]);
        assertEquals("2.0 高字节", (byte) 0x7F, out[1]);
        assertEquals("-2.0 低字节", (byte) 0x00, out[2]);
        assertEquals("-2.0 高字节", (byte) 0x80, out[3]);
    }

    @Test
    public void floatToPcm16_littleEndianByteOrder() {
        float[] in = {1.0f};
        byte[] out = new byte[2];
        PcmConverters.floatToPcm16(in, 0, 1, out);
        // 1.0 → 32767 → 小端 {0xFF, 0x7F}
        assertEquals((byte) 0xFF, out[0]);
        assertEquals((byte) 0x7F, out[1]);
    }

    @Test
    public void roundTrip_errorWithinQuantizationStep() {
        java.util.Random rnd = new java.util.Random(42);
        for (int i = 0; i < 1000; i++) {
            float orig = rnd.nextFloat() * 2f - 1f; // [-1,1)
            byte[] bytes = new byte[2];
            PcmConverters.floatToPcm16(new float[]{orig}, 0, 1, bytes);
            float[] restored = new float[1];
            PcmConverters.pcm16ToFloat(bytes, 0, 1, 1, restored);
            assertTrue("往返误差应小于一个量化步长 @" + orig,
                    Math.abs(orig - restored[0]) < (1.0 / 32768.0) + 1e-6);
        }
    }
}
