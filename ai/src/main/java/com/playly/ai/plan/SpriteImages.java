package com.playly.ai.plan;

import javax.imageio.ImageIO;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;

final class SpriteImages {
    private SpriteImages() {}

    static Map<String, String> sprites(byte[] image, ArtPlan plan) throws IOException {
        var source = decode(image);
        int grid = plan.grid();
        if (Math.abs(source.getWidth() - source.getHeight()) > 4 || source.getWidth() < grid * 48) {
            throw new IOException("Unexpected atlas dimensions");
        }
        var files = new TreeMap<String, String>();
        int matte = matte(source, "green".equals(plan.chroma()));
        int[] columns = splits(source, grid, matte, true);
        int[] rows = splits(source, grid, matte, false);
        for (int i = 0; i < plan.sprites().size(); i++) {
            int col = i % grid;
            int row = i / grid;
            var cell = source.getSubimage(columns[col], rows[row], columns[col + 1] - columns[col], rows[row + 1] - rows[row]);
            var sprite = cut(cell, matte);
            if (sprite != null) files.put(plan.sprites().get(i).name() + ".png", encode(resize(sprite, 176, true), "png"));
        }
        return files;
    }

    static String background(byte[] image) throws IOException {
        var source = decode(image);
        if (source.getWidth() < 384 || source.getHeight() < 256) throw new IOException("Background is too small");
        return encode(resize(source, 960, false), "jpg");
    }

    private static int matte(BufferedImage source, boolean green) {
        int[][] channels = new int[3][256];
        int samples = 0;
        int w = source.getWidth(), h = source.getHeight();
        for (int i = 0; i < Math.max(w, h); i += 3) {
            for (int side = 0; side < 4; side++) {
                int x = side < 2 ? Math.min(w - 1, i) : side == 2 ? 0 : w - 1;
                int y = side >= 2 ? Math.min(h - 1, i) : side == 0 ? 0 : h - 1;
                int pixel = source.getRGB(x, y);
                int r = pixel >> 16 & 255, g = pixel >> 8 & 255, b = pixel & 255;
                if (pixel >>> 24 < 200 || (green ? g < Math.max(r, b) + 35
                        : Math.min(r, b) < g + 35)) continue;
                channels[0][r]++;
                channels[1][g]++;
                channels[2][b]++;
                samples++;
            }
        }
        if (samples < 30) return green ? 0x00ff00 : 0xff00ff;
        int color = 0;
        for (int[] channel : channels) {
            int remaining = (samples + 1) / 2;
            int value = 0;
            while ((remaining -= channel[value]) > 0) value++;
            color = color << 8 | value;
        }
        return color;
    }

    private static int[] splits(BufferedImage source, int grid, int matte, boolean columns) {
        int length = columns ? source.getWidth() : source.getHeight();
        int other = columns ? source.getHeight() : source.getWidth();
        int[] splits = new int[grid + 1];
        splits[grid] = length;
        int radius = Math.max(2, length / (grid * 10));
        for (int i = 1; i < grid; i++) {
            int center = length * i / grid;
            int bestScore = Integer.MAX_VALUE;
            for (int position = center - radius; position <= center + radius; position++) {
                int score = Math.abs(position - center);
                for (int j = 0; j < other; j += 2) {
                    int pixel = columns ? source.getRGB(position, j) : source.getRGB(j, position);
                    if ((pixel >>> 24) > 40 && distance(pixel, matte) > 70) score += radius;
                }
                if (score < bestScore) {
                    bestScore = score;
                    splits[i] = position;
                }
            }
        }
        return splits;
    }

    private static int distance(int pixel, int matte) {
        return Math.max(Math.abs((pixel >> 16 & 255) - (matte >> 16 & 255)),
                Math.max(Math.abs((pixel >> 8 & 255) - (matte >> 8 & 255)), Math.abs((pixel & 255) - (matte & 255))));
    }

    private static BufferedImage cut(BufferedImage cell, int matte) {
        int width = cell.getWidth();
        int height = cell.getHeight();
        var sprite = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        int x0 = width, y0 = height, x1 = -1, y1 = -1, area = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int pixel = cell.getRGB(x, y);
                int distance = distance(pixel, matte);
                int alpha = Math.min(pixel >>> 24, Math.max(0, Math.min(255, (distance - 43) * 255 / 27)));
                if (alpha < 22) continue;
                int r = pixel >> 16 & 255, g = pixel >> 8 & 255, b = pixel & 255;
                if (alpha < 255) {
                    r = removeSpill(r, matte >> 16 & 255, alpha);
                    g = removeSpill(g, matte >> 8 & 255, alpha);
                    b = removeSpill(b, matte & 255, alpha);
                }
                sprite.setRGB(x, y, alpha << 24 | r << 16 | g << 8 | b);
                x0 = Math.min(x0, x);
                x1 = Math.max(x1, x);
                y0 = Math.min(y0, y);
                y1 = Math.max(y1, y);
                area++;
            }
        }
        int w = x1 - x0 + 1, h = y1 - y0 + 1;
        if (w < 16 || h < 16 || area < width * height / 50 || area > width * height * 3 / 4
                || x0 < 2 || y0 < 2 || x1 > width - 3 || y1 > height - 3) return null;
        return sprite.getSubimage(x0, y0, w, h);
    }

    private static int removeSpill(int component, int matte, int alpha) {
        return Math.max(0, Math.min(255, (component * 255 - matte * (255 - alpha)) / alpha));
    }

    private static BufferedImage decode(byte[] image) throws IOException {
        try (var input = ImageIO.createImageInputStream(new ByteArrayInputStream(image))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("Unknown image format");
            var reader = readers.next();
            try {
                reader.setInput(input, true, true);
                if (reader.getWidth(0) > 2048 || reader.getHeight(0) > 2048) throw new IOException("Image is too large");
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        }
    }

    private static BufferedImage resize(BufferedImage input, int limit, boolean alpha) {
        double scale = Math.min(1, limit / (double) Math.max(input.getWidth(), input.getHeight()));
        var result = new BufferedImage(Math.max(1, (int) Math.round(input.getWidth() * scale)),
                Math.max(1, (int) Math.round(input.getHeight() * scale)),
                alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        var g = result.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(input, 0, 0, result.getWidth(), result.getHeight(), null);
        } finally {
            g.dispose();
        }
        return result;
    }

    private static String encode(BufferedImage image, String format) throws IOException {
        var output = new ByteArrayOutputStream();
        if (!ImageIO.write(image, format, output)) throw new IOException("Image encoding unavailable");
        return Base64.getEncoder().encodeToString(output.toByteArray());
    }
}
