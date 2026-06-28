package com.echovale.dsp.register;

/**
 * 声区颜色工具（v7）：ARGB 颜色加权混合，用于声区切换处的平滑颜色过渡。
 *
 * <p>纯 Java 实现，不依赖 Android 框架，可在 core-dsp 单元测试。
 */
public final class RegisterColorUtils {

    private RegisterColorUtils() {}

    /**
     * 按比例混合两个 ARGB 颜色。
     *
     * @param color1 起始颜色（ratio=0 时返回）
     * @param color2 目标颜色（ratio=1 时返回）
     * @param ratio  混合比例 [0,1]，超出范围会被钳制
     * @return 混合后的 ARGB 颜色，各通道（A/R/G/B）独立加权平均
     */
    public static int mixColor(int color1, int color2, float ratio) {
        float r = clamp(ratio);
        int a1 = (color1 >>> 24) & 0xFF;
        int r1 = (color1 >>> 16) & 0xFF;
        int g1 = (color1 >>> 8) & 0xFF;
        int b1 = color1 & 0xFF;
        int a2 = (color2 >>> 24) & 0xFF;
        int r2 = (color2 >>> 16) & 0xFF;
        int g2 = (color2 >>> 8) & 0xFF;
        int b2 = color2 & 0xFF;
        int a = Math.round(a1 * (1 - r) + a2 * r);
        int red = Math.round(r1 * (1 - r) + r2 * r);
        int green = Math.round(g1 * (1 - r) + g2 * r);
        int blue = Math.round(b1 * (1 - r) + b2 * r);
        return (a << 24) | (red << 16) | (green << 8) | blue;
    }

    private static float clamp(float v) {
        if (v < 0f) return 0f;
        if (v > 1f) return 1f;
        return v;
    }
}
