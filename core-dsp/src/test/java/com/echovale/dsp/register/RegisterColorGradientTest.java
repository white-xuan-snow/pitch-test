package com.echovale.dsp.register;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * {@link Register} 颜色方案测试（v7 TDD）：验证暖→冷渐变属性。
 *
 * <p>声区按音高从低到高应为暖→冷渐变，相邻声区颜色差异小（过渡自然）：
 * <pre>
 * CHEST(暖红) → WEAK_MIX(浅红) → STRONG_MIX(橙黄) → FALSETTO(黄绿) → HEAD(青绿) → WHISTLE(蓝)
 * </pre>
 */
public class RegisterColorGradientTest {

    /** 相邻声区颜色 RGB 欧氏距离上限（确保过渡平缓）。 */
    private static final double MAX_NEIGHBOR_DISTANCE = 80.0;
    /** NONE 应为中性灰，不参与暖冷渐变。 */
    private static final int EXPECTED_NONE_COLOR = 0xFFB0BEC5;

    /** 按音高从低到高的声区顺序。 */
    private static final Register[] PITCH_ORDER = {
        Register.CHEST, Register.WEAK_MIX, Register.STRONG_MIX,
        Register.FALSETTO, Register.HEAD, Register.WHISTLE
    };

    @Test
    public void none_isNeutralGray() {
        assertEqualsRgb(EXPECTED_NONE_COLOR, Register.NONE.getColor());
    }

    @Test
    public void adjacentRegisters_haveSmallColorDistance() {
        for (int i = 0; i < PITCH_ORDER.length - 1; i++) {
            double dist = rgbDistance(PITCH_ORDER[i].getColor(), PITCH_ORDER[i + 1].getColor());
            assertTrue(
                PITCH_ORDER[i] + " → " + PITCH_ORDER[i + 1]
                    + " 颜色距离 " + dist + " 超过阈值 " + MAX_NEIGHBOR_DISTANCE,
                dist <= MAX_NEIGHBOR_DISTANCE);
        }
    }

    @Test
    public void chest_isWarmRed() {
        // CHEST 应为暖红色调：R 高，G/B 低
        int c = Register.CHEST.getColor();
        int r = (c >> 16) & 0xFF;
        int g = (c >> 8) & 0xFF;
        int b = c & 0xFF;
        assertTrue("CHEST R 应 > 200", r > 200);
        assertTrue("CHEST G 应 < 150", g < 150);
        assertTrue("CHEST B 应 < 150", b < 150);
    }

    @Test
    public void whistle_isCoolBlue() {
        // WHISTLE 应为冷蓝色调：B 高，R/G 低
        int c = Register.WHISTLE.getColor();
        int r = (c >> 16) & 0xFF;
        int g = (c >> 8) & 0xFF;
        int b = c & 0xFF;
        assertTrue("WHISTLE B 应 > 200", b > 200);
        assertTrue("WHISTLE R 应 < 150", r < 150);
    }

    @Test
    public void gradient_progressesWarmToCool() {
        // 从 CHEST 到 WHISTLE，R 通道应整体递减（暖→冷）
        int firstR = (Register.CHEST.getColor() >> 16) & 0xFF;
        int lastR = (Register.WHISTLE.getColor() >> 16) & 0xFF;
        assertTrue("暖→冷渐变：CHEST R 应大于 WHISTLE R", firstR > lastR);
    }

    // ---- helpers ----

    private static double rgbDistance(int c1, int c2) {
        int dr = ((c1 >> 16) & 0xFF) - ((c2 >> 16) & 0xFF);
        int dg = ((c1 >> 8) & 0xFF) - ((c2 >> 8) & 0xFF);
        int db = (c1 & 0xFF) - (c2 & 0xFF);
        return Math.sqrt(dr * dr + dg * dg + db * db);
    }

    private static void assertEqualsRgb(int expected, int actual) {
        assertTrue("期望 " + Integer.toHexString(expected)
                + " 实际 " + Integer.toHexString(actual),
                expected == actual);
    }
}
