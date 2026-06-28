package com.echovale.dsp.register;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * {@link RegisterColorUtils} 契约测试（TDD：先红后绿）。
 *
 * <p>验证 ARGB 颜色加权混合逻辑：用于声区切换处的平滑颜色过渡。
 */
public class RegisterColorUtilsTest {

    @Test
    public void mixColor_ratio0_returnsFirstColor() {
        int red = 0xFFE57373;
        int blue = 0xFF5C9CE6;
        assertEquals(red, RegisterColorUtils.mixColor(red, blue, 0f));
    }

    @Test
    public void mixColor_ratio1_returnsSecondColor() {
        int red = 0xFFE57373;
        int blue = 0xFF5C9CE6;
        assertEquals(blue, RegisterColorUtils.mixColor(red, blue, 1f));
    }

    @Test
    public void mixColor_ratioHalf_returnsAverage() {
        // 黑白各半应为灰色 0xFF808080
        int black = 0xFF000000;
        int white = 0xFFFFFFFF;
        int result = RegisterColorUtils.mixColor(black, white, 0.5f);
        assertEquals(0xFF808080, result);
    }

    @Test
    public void mixColor_preservesAlphaChannel() {
        int semiRed = 0x80E57373;
        int semiBlue = 0x805C9CE6;
        int result = RegisterColorUtils.mixColor(semiRed, semiBlue, 0.5f);
        // Alpha 通道也应混合：0x80 与 0x80 平均仍为 0x80
        assertEquals(0x80, (result >>> 24) & 0xFF);
    }

    @Test
    public void mixColor_ratioBelow0_clampedTo0() {
        int red = 0xFFE57373;
        int blue = 0xFF5C9CE6;
        assertEquals(red, RegisterColorUtils.mixColor(red, blue, -0.5f));
    }

    @Test
    public void mixColor_ratioAbove1_clampedTo1() {
        int red = 0xFFE57373;
        int blue = 0xFF5C9CE6;
        assertEquals(blue, RegisterColorUtils.mixColor(red, blue, 1.5f));
    }

    @Test
    public void mixColor_rgbChannels_averagedIndependently() {
        // 红 (255,0,0) 与蓝 (0,0,255) 各半 → (128,0,128) 紫
        int red = 0xFFFF0000;
        int blue = 0xFF0000FF;
        int result = RegisterColorUtils.mixColor(red, blue, 0.5f);
        assertEquals(0xFF800080, result);
    }
}
