// SPDX-License-Identifier: GPL-3.0-or-later

import javax.imageio.ImageIO;
import javax.xml.parsers.DocumentBuilderFactory;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/**
 * Renders the app icon: ROCKETRY's CI symbol (the curves of ic_brand.xml, unchanged) as a solid
 * metal emblem on a navy, sunburst-brushed metal plate. A small path tracer: the symbol is an
 * extruded, rounded distance field; light comes from a virtual photo studio. PC only.
 *
 * Usage: java EmblemRender.java ic_brand.xml out.png width height unitsWide centreX centreY samples
 * (units: the symbol is 134 wide; centreX/centreY: where the symbol's centre is, as parts of the picture)
 */
public final class EmblemRender {
    private static final double CX = 143.399, CY = 115.756; // centre of the symbol in the vector
    private static final double HALF = 76;                   // the distance field covers ±HALF units
    private static final int GRID = 1500;
    private static final double BASE = 0.6, TOP = 14.2, ROUND = 4.5; // gap under the emblem, its top, edge radius

    /** Signed distances (negative inside) to the silver body and the orange flame. */
    private static float[][] field = new float[2][];

    private record V(double x, double y, double z) {
        V add(V o) { return new V(x + o.x, y + o.y, z + o.z); }
        V sub(V o) { return new V(x - o.x, y - o.y, z - o.z); }
        V mul(double s) { return new V(x * s, y * s, z * s); }
        V mul(V o) { return new V(x * o.x, y * o.y, z * o.z); }
        double dot(V o) { return x * o.x + y * o.y + z * o.z; }
        V cross(V o) { return new V(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x); }
        V unit() { return mul(1 / Math.sqrt(dot(this))); }
    }

    public static void main(String[] args) throws Exception {
        int width = Integer.parseInt(args[2]), height = Integer.parseInt(args[3]), samples = Integer.parseInt(args[7]);
        double units = Double.parseDouble(args[4]), centreX = Double.parseDouble(args[5]), centreY = Double.parseDouble(args[6]);
        var paths = paths(new File(args[0]));
        field[1] = distances(paths.get(0)); // the flame is its own path in the CI vector
        field[0] = distances(paths.get(1));

        var camera = new V(-70, -125, 430);
        double pixel = units / width;
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        int side = (int) Math.ceil(Math.sqrt(samples));
        IntStream.range(0, height).parallel().forEach(row -> {
            for (int col = 0; col < width; col++) {
                var random = new SplittableRandom(row * 1_000_003L + col);
                double r = 0, g = 0, b = 0;
                for (int s = 0; s < side * side; s++) {
                    double px = col + (s % side + random.nextDouble()) / side, py = row + (s / side + random.nextDouble()) / side;
                    // A shifted lens: the plate stays parallel to the picture, so the ring stays round
                    // while the emblem's sides show.
                    var target = new V((px - centreX * width) * pixel, (centreY * height - py) * pixel, 7);
                    var c = trace(camera, target.sub(camera).unit(), random);
                    // Limits single very bright samples, which would show as specks.
                    double max = Math.max(c.x, Math.max(c.y, c.z)), limit = max > 9 ? 9 / max : 1;
                    r += c.x * limit;
                    g += c.y * limit;
                    b += c.z * limit;
                }
                int n = side * side;
                // Slightly darker corners keep the eye on the emblem.
                double dx = (col + 0.5) / width - centreX, dy = ((row + 0.5) / height - centreY) * height / width;
                double vignette = 1 - 0.62 * Math.min(1, (dx * dx + dy * dy) / 0.5);
                image.setRGB(col, row, tone(r / n * vignette) << 16 | tone(g / n * vignette) << 8 | tone(b / n * vignette));
            }
        });
        ImageIO.write(image, "png", new File(args[1]));
        System.out.println("wrote " + args[1] + " " + width + "x" + height + ", " + side * side + " samples");
    }

    // ---- Shape

    private static List<Path2D> paths(File vector) throws Exception {
        var nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(vector).getElementsByTagName("path");
        var result = new ArrayList<Path2D>();
        for (int i = 0; i < nodes.getLength(); i++) {
            String data = nodes.item(i).getAttributes().getNamedItem("android:pathData").getNodeValue();
            var path = new Path2D.Double(Path2D.WIND_NON_ZERO);
            var matcher = Pattern.compile("([MLCZ])([^MLCZ]*)").matcher(data);
            while (matcher.find()) {
                double[] n = matcher.group(2).isBlank() ? new double[0]
                        : Pattern.compile("[\\s,]+").splitAsStream(matcher.group(2).trim()).mapToDouble(Double::parseDouble).toArray();
                for (int k = 0; k < n.length; k += 2) { // centred, y up
                    n[k] -= CX;
                    n[k + 1] = CY - n[k + 1];
                }
                switch (matcher.group(1)) {
                    case "M" -> path.moveTo(n[0], n[1]);
                    case "L" -> { for (int k = 0; k < n.length; k += 2) path.lineTo(n[k], n[k + 1]); }
                    case "C" -> { for (int k = 0; k < n.length; k += 6) path.curveTo(n[k], n[k + 1], n[k + 2], n[k + 3], n[k + 4], n[k + 5]); }
                    default -> path.closePath();
                }
            }
            result.add(path);
        }
        if (result.size() != 2) throw new IllegalStateException("Expected the flame and the body, found " + result.size() + " paths");
        return result;
    }

    /** Exact distances to the outline, so that polished edges reflect smoothly. */
    private static float[] distances(Path2D path) {
        var lines = new ArrayList<double[]>();
        double[] p = new double[6];
        double x = 0, y = 0, startX = 0, startY = 0;
        for (var it = path.getPathIterator(null, 0.003); !it.isDone(); it.next()) {
            int type = it.currentSegment(p);
            if (type == PathIterator.SEG_MOVETO) {
                if (x != startX || y != startY) lines.add(new double[]{x, y, startX, startY});
                startX = p[0];
                startY = p[1];
            } else {
                double toX = type == PathIterator.SEG_CLOSE ? startX : p[0], toY = type == PathIterator.SEG_CLOSE ? startY : p[1];
                if (toX != x || toY != y) lines.add(new double[]{x, y, toX, toY});
                p[0] = toX;
                p[1] = toY;
            }
            x = p[0];
            y = p[1];
        }
        if (x != startX || y != startY) lines.add(new double[]{x, y, startX, startY});
        double[][] segments = lines.toArray(new double[0][]);
        float[] result = new float[GRID * GRID];
        IntStream.range(0, GRID).parallel().forEach(row -> {
            for (int col = 0; col < GRID; col++) {
                double gx = -HALF + 2 * HALF * col / (GRID - 1), gy = -HALF + 2 * HALF * row / (GRID - 1), best = 1e9;
                for (double[] s : segments) {
                    double dx = s[2] - s[0], dy = s[3] - s[1];
                    double t = Math.max(0, Math.min(1, ((gx - s[0]) * dx + (gy - s[1]) * dy) / (dx * dx + dy * dy)));
                    double ex = gx - s[0] - t * dx, ey = gy - s[1] - t * dy;
                    best = Math.min(best, ex * ex + ey * ey);
                }
                result[row * GRID + col] = (float) (path.contains(gx, gy) ? -Math.sqrt(best) : Math.sqrt(best));
            }
        });
        return result;
    }

    private static double flat(int part, double x, double y) {
        double u = (x + HALF) / (2 * HALF) * (GRID - 1), v = (y + HALF) / (2 * HALF) * (GRID - 1);
        double cu = Math.max(0, Math.min(GRID - 1.001, u)), cv = Math.max(0, Math.min(GRID - 1.001, v));
        int i = (int) cu, j = (int) cv;
        double a = cu - i, b = cv - j;
        float[] f = field[part];
        int k = j * GRID + i;
        double value = (f[k] * (1 - a) + f[k + 1] * a) * (1 - b) + (f[k + GRID] * (1 - a) + f[k + GRID + 1] * a) * b;
        double outside = Math.hypot(u - cu, v - cv) * 2 * HALF / (GRID - 1);
        return value + outside;
    }

    /** Distance to one extruded part with rounded edges. */
    private static double solid(int part, double x, double y, double z) {
        double across = flat(part, x, y) + ROUND;
        double along = Math.abs(z - (BASE + TOP) / 2) - ((TOP - BASE) / 2 - ROUND);
        double a = Math.max(across, 0), b = Math.max(along, 0);
        return Math.min(Math.max(across, along), 0) + Math.sqrt(a * a + b * b) - ROUND;
    }

    private static double scene(double x, double y, double z) { return Math.min(solid(0, x, y, z), solid(1, x, y, z)); }

    /** Distance along the ray to the emblem, or -1. */
    private static double hit(V o, V d, double from) {
        double near = from, far = 1e9;
        if (Math.abs(d.z) < 1e-9) {
            if (o.z < 0 || o.z > TOP) return -1;
        } else {
            double t1 = -o.z / d.z, t2 = (TOP - o.z) / d.z;
            near = Math.max(near, Math.min(t1, t2));
            far = Math.max(t1, t2);
        }
        for (int i = 0; i < 160 && near < far && near < 900; i++) {
            double x = o.x + d.x * near, y = o.y + d.y * near, z = o.z + d.z * near;
            if (x * x + y * y > 110 * 110 && x * d.x + y * d.y > 0) return -1; // past the emblem
            double distance = scene(x, y, z);
            if (distance < 0.004) return near;
            near += distance * 0.92;
        }
        return -1;
    }

    // ---- Light

    private static double smooth(double low, double high, double x) {
        double t = Math.max(0, Math.min(1, (x - low) / (high - low)));
        return t * t * (3 - 2 * t);
    }

    private static double panel(V d, V centre, V right, double halfWidth, double halfHeight, double soft) {
        double front = d.dot(centre);
        if (front <= 0.05) return 0;
        double u = Math.abs(d.dot(right) / front), v = Math.abs(d.dot(centre.cross(right)) / front);
        return (1 - smooth(halfWidth - soft, halfWidth + soft, u)) * (1 - smooth(halfHeight - soft, halfHeight + soft, v));
    }

    private static final V KEY = new V(-0.52, 0.62, 0.59).unit(), KEY_RIGHT = new V(0.77, 0.64, 0).unit();
    private static final V STRIP = new V(0.90, 0.05, 0.43).unit(), STRIP_RIGHT = new V(-0.43, 0, 0.90).unit();
    private static final V WARM = new V(-0.62, -0.70, 0.35).unit(), WARM_RIGHT = new V(0.75, -0.66, 0).unit();

    /** A dark studio with a large soft light above left, a cool strip on the right and a warm light below. */
    private static V studio(V d) {
        double up = smooth(-0.9, 1, d.y), facing = smooth(0.0, 1, d.z);
        var light = new V(0.045, 0.06, 0.12).mul(0.25 + 0.9 * up).add(new V(0.50, 0.53, 0.60).mul(facing * facing * smooth(-0.35, 0.75, d.y + 0.45 * d.x * -1)));
        light = light.add(new V(1.0, 0.985, 0.95).mul(8.5 * panel(d, KEY, KEY_RIGHT, 0.70, 0.40, 0.10)));
        light = light.add(new V(0.72, 0.84, 1.0).mul(5.0 * panel(d, STRIP, STRIP_RIGHT, 0.16, 1.0, 0.07)));
        return light.add(new V(1.0, 0.56, 0.20).mul(1.9 * panel(d, WARM, WARM_RIGHT, 0.75, 0.26, 0.16)));
    }

    private static double gauss(SplittableRandom random) {
        return Math.sqrt(-2 * Math.log(1 - random.nextDouble())) * Math.cos(2 * Math.PI * random.nextDouble());
    }

    /** A fixed pseudo-random value for each fine brush line of the plate. */
    private static double line(double angle) {
        long n = (long) Math.floor(angle);
        double t = angle - n;
        t = t * t * (3 - 2 * t);
        return hash(n) * (1 - t) + hash(n + 1) * t;
    }

    private static double hash(long n) {
        long h = n * 0x9E3779B97F4A7C15L;
        h = (h ^ (h >>> 31)) * 0xBF58476D1CE4E5B9L;
        return ((h ^ (h >>> 27)) >>> 11) / (double) (1L << 53) * 2 - 1;
    }

    private static V trace(V o, V d, SplittableRandom random) {
        var weight = new V(1, 1, 1);
        double from = 0;
        for (int bounce = 0; bounce < 6; bounce++) {
            double t = hit(o, d, from), ground = d.z < 0 ? -o.z / d.z : -1;
            if (t < 0 && ground <= 1e-6) return weight.mul(studio(d));
            V normal, colour;
            double rough;
            if (t >= 0) {
                o = o.add(d.mul(t));
                double e = 0.11;
                normal = new V(scene(o.x + e, o.y, o.z) - scene(o.x - e, o.y, o.z), scene(o.x, o.y + e, o.z) - scene(o.x, o.y - e, o.z),
                        scene(o.x, o.y, o.z + e) - scene(o.x, o.y, o.z - e)).unit();
                // A slightly domed badge: reflections sweep across it instead of filling it evenly.
                normal = normal.add(new V(o.x, o.y, 0).mul(0.0042 * Math.max(0, normal.z))).unit();
                boolean flame = solid(1, o.x, o.y, o.z) < solid(0, o.x, o.y, o.z);
                colour = flame ? new V(1.0, 0.235, 0.012) : new V(0.94, 0.945, 0.96);
                rough = flame ? 0.07 : 0.04;
                normal = normal.add(new V(gauss(random), gauss(random), gauss(random)).mul(rough)).unit();
                o = o.add(normal.mul(0.03));
            } else {
                o = o.add(d.mul(ground));
                double radius = Math.hypot(o.x, o.y), angle = Math.atan2(o.y, o.x);
                if (random.nextDouble() < 0.40) {
                    // Navy lacquer: scatters light evenly, so the emblem casts a soft shadow.
                    double phi = 2 * Math.PI * random.nextDouble(), r = Math.sqrt(random.nextDouble());
                    weight = weight.mul(new V(0.015, 0.022, 0.072));
                    d = new V(r * Math.cos(phi), r * Math.sin(phi), Math.sqrt(1 - r * r));
                    o = new V(o.x, o.y, 0.01);
                    from = 0.02;
                    continue;
                }
                // Brushed outwards from the centre, like a watch dial: light spreads across the brush lines.
                var along = radius < 1e-6 ? new V(1, 0, 0) : new V(o.x / radius, o.y / radius, 0);
                var across = new V(-along.y, along.x, 0);
                double brushed = 0.075 * line(angle * 330) + 0.045 * line(angle * 110 + 1000);
                normal = new V(0, 0, 1).add(across.mul(brushed + 0.24 * gauss(random))).add(along.mul(0.0016 * radius + 0.045 * gauss(random))).unit();
                colour = new V(0.036, 0.054, 0.190);
                o = new V(o.x, o.y, 0.01);
            }
            double cos = -d.dot(normal);
            if (cos <= 0) return new V(0, 0, 0);
            double edge = Math.pow(1 - cos, 5);
            weight = weight.mul(colour.add(new V(1, 1, 1).sub(colour).mul(edge)));
            d = d.add(normal.mul(2 * cos));
            from = 0.02;
            if (t < 0 && d.z <= 0) return new V(0, 0, 0);
        }
        return weight.mul(0.04);
    }

    /** Film-like tone curve (ACES fit), then sRGB. */
    private static int tone(double x) {
        x *= 0.80;
        double y = Math.max(0, Math.min(1, x * (2.51 * x + 0.03) / (x * (2.43 * x + 0.59) + 0.14)));
        return (int) Math.round(255 * (y <= 0.0031308 ? 12.92 * y : 1.055 * Math.pow(y, 1 / 2.4) - 0.055));
    }
}
