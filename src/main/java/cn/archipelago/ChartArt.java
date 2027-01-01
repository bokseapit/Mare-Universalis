package cn.archipelago;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;

final class ChartArt {
    static final int BRASS = 0xffd1ab69;
    static final int DARK_BRASS = 0xff705539;
    static final int IVORY = 0xfff6e8c4;
    static final int AMBER = 0xffe4b165;
    private static final int[] MINI_COLORS = {
        0xff0a2133, 0xff10324a, 0xff1a5068, 0xff2b7287, 0xff1d2b2c,
        0xffcbb686, 0xff5f8c5b, 0xff859462, 0xffaca89b
    };
    private static final int[] ATLAS_COLORS = {
        0xff102939, 0xff1a3e51, 0xff2c5c69, 0xff4b8180, 0xff20332e,
        0xffd2b47d, 0xff788760, 0xffa09363, 0xffb59172
    };

    private ChartArt() {}

    static int argbToAbgr(int argb) {
        return (argb & 0xff00ff00) | ((argb & 0x00ff0000) >>> 16) | ((argb & 0x000000ff) << 16);
    }

    static void writePixels(NativeImage image, int[] colors) {
        int width = image.getWidth();
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < width; x++) image.setPixelRGBA(x, y, argbToAbgr(colors[y * width + x]));
        }
    }

    // The extra sample on each side keeps coastlines and borders continuous at the viewport edges.
    static int[] sampleAxis(int length, double center, double step) {
        int[] axis = new int[length + 2];
        for (int i = 0; i < axis.length; i++) axis[i] = (int) Math.floor(center + (i - (length + 1) * .5) * step);
        return axis;
    }

    static byte[] sampleTerrain(int[] xs, int[] zs, long seed) {
        int width = xs.length;
        byte[] heights = new byte[width * zs.length];
        // Visit a whole atlas tile at a time so WorldChart can reuse its thread-local tile lookup.
        for (int z = 0; z < zs.length;) {
            int endZ = tileEnd(zs, z);
            for (int x = 0; x < width;) {
                int endX = tileEnd(xs, x);
                for (int j = z; j < endZ; j++) {
                    for (int i = x; i < endX; i++) heights[j * width + i] = (byte) SeaTerrain.surface(xs[i], zs[j], seed);
                }
                x = endX;
            }
            z = endZ;
        }
        return heights;
    }

    private static int tileEnd(int[] axis, int start) {
        int tile = axis[start] >> 7;
        int end = start + 1;
        while (end < axis.length && (axis[end] >> 7) == tile) end++;
        return end;
    }

    static int terrainColor(byte[] heights, int cell, int stride, boolean atlas) {
        int h = Byte.toUnsignedInt(heights[cell]);
        int[] colors = atlas ? ATLAS_COLORS : MINI_COLORS;
        if (h < 63) {
            int band = h < 40 ? 0 : h < 54 ? 1 : h < 61 ? 2 : 3;
            if (!atlas) return colors[band];
            if (h < 28) return mix(colors[0], 0xff081c2b, .55);
            return h % 5 == 0 ? mix(colors[band], 0xff83b4ad, .10) : colors[band];
        }
        if (heights[cell - 1] < 63 || heights[cell + 1] < 63
            || heights[cell - stride] < 63 || heights[cell + stride] < 63) return colors[4];
        int color = colors[h < 67 ? 5 : h < 78 ? 6 : h < 90 ? 7 : 8];
        return atlas && h >= 70 && h % 8 == 0 ? mix(color, 0xff342b22, .15) : color;
    }

    static int mix(int base, int tint, double weight) {
        int r = (int) (((base >> 16) & 255) * (1 - weight) + ((tint >> 16) & 255) * weight);
        int g = (int) (((base >> 8) & 255) * (1 - weight) + ((tint >> 8) & 255) * weight);
        int b = (int) ((base & 255) * (1 - weight) + (tint & 255) * weight);
        return 0xff000000 | r << 16 | g << 8 | b;
    }

    static void frame(GuiGraphics g, int x, int y, int w, int h) {
        g.renderOutline(x - 2, y - 2, w + 4, h + 4, DARK_BRASS);
        g.renderOutline(x - 1, y - 1, w + 2, h + 2, BRASS);
    }

    static void pennant(GuiGraphics g, double x, double y, double yaw, double size, int light, int shade) {
        double dx = Math.sin(yaw), dy = -Math.cos(yaw);
        double tipX = x + dx * size, tipY = y + dy * size;
        double sternX = x - dx * size * .65, sternY = y - dy * size * .65;
        double wingX = -dy * size * .48, wingY = dx * size * .48;
        triangle(g, tipX, tipY, sternX - wingX, sternY - wingY, x, y, light);
        triangle(g, tipX, tipY, x, y, sternX + wingX, sternY + wingY, shade);
    }

    static void diamond(GuiGraphics g, double x, double y, double radius, int color) {
        triangle(g, x, y - radius, x - radius, y, x + radius, y, color);
        triangle(g, x, y + radius, x + radius, y, x - radius, y, color);
    }

    static void triangle(GuiGraphics g, double ax, double ay, double bx, double by,
                         double cx, double cy, int color) {
        quad(g, ax, ay, bx, by, cx, cy, cx, cy, color, color);
    }

    static void line(GuiGraphics g, double ax, double ay, double bx, double by, double width, int start, int end) {
        double dx = bx - ax, dy = by - ay;
        double length = Math.hypot(dx, dy);
        if (length < .01) return;
        double nx = -dy * width / (2 * length), ny = dx * width / (2 * length);
        quad(g, ax - nx, ay - ny, ax + nx, ay + ny, bx + nx, by + ny, bx - nx, by - ny, start, end);
    }

    private static void quad(GuiGraphics g, double ax, double ay, double bx, double by,
                             double cx, double cy, double dx, double dy, int start, int end) {
        var pose = g.pose().last().pose();
        var buffer = g.bufferSource().getBuffer(RenderType.gui());
        buffer.addVertex(pose, (float) ax, (float) ay, 0).setColor(start);
        buffer.addVertex(pose, (float) bx, (float) by, 0).setColor(start);
        buffer.addVertex(pose, (float) cx, (float) cy, 0).setColor(end);
        buffer.addVertex(pose, (float) dx, (float) dy, 0).setColor(end);
    }
}
