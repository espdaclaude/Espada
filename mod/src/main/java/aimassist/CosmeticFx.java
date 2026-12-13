package aimassist;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Косметика из лаунчера: крылья, плащи, нимбы, шляпы. Лаунчер пишет выбор в config/espada-cosmetics.json
 * (+ config/espada-cosmetic.png), мод читает его сам и подхватывает изменения на лету («Применить в игре»).
 * Рисуется на вашем персонаже от третьего лица, везде: в одиночном мире и на любом сервере, без проверки списка серверов.
 * Текстура крыла/плаща режется на цветные ячейки и рисуется тем же конвейером, что и HitFx (без новых ресурсов).
 */
public class CosmeticFx {
    private static final String FILE = "espada-cosmetics.json", PNG = "espada-cosmetic.png";

    /** Ячейка текстуры: прямоугольник в пикселях текстуры + цвет. */
    private record Cell(float x0, float y0, float x1, float y1, float r, float g, float b, float a) {}

    private static String type = "", kind = "";
    private static JsonObject params = new JsonObject();
    private static final List<Cell> cells = new ArrayList<>();
    private static float texW = 1, texH = 1;
    private static long nextPoll = 0, lastMod = Long.MIN_VALUE, lastPngMod = Long.MIN_VALUE;

    // ---------- чтение конфига ----------
    private static Path dir() { return FabricLoader.getInstance().getConfigDir(); }

    private static long mod(Path p) {
        try { return Files.exists(p) ? Files.getLastModifiedTime(p).toMillis() : -1L; } catch (Exception e) { return -2L; }
    }

    private static void poll() {
        long now = System.currentTimeMillis();
        if (now < nextPoll) return;
        nextPoll = now + 700;
        Path js = dir().resolve(FILE), png = dir().resolve(PNG);
        long m = mod(js), pm = mod(png);
        if (m == lastMod && pm == lastPngMod) return;
        lastMod = m; lastPngMod = pm;
        type = ""; kind = ""; params = new JsonObject(); cells.clear();
        if (m < 0) return;
        try {
            JsonObject o = JsonParser.parseString(Files.readString(js, StandardCharsets.UTF_8)).getAsJsonObject();
            String t = str(o, "type");
            kind = str(o, "kind");
            if (o.has("params") && o.get("params").isJsonObject()) params = o.getAsJsonObject("params");
            if (t.equals("wings") || t.equals("cape")) {
                if (pm < 0) return;
                BufferedImage img = ImageIO.read(png.toFile());
                if (img == null) return;
                if (t.equals("wings")) buildCells(img, 7, 0, 0, img.getWidth(), img.getHeight());
                else { // плащ: задняя грань 10×16 с отступом (12, 1) в раскладке 64×32
                    float k = img.getWidth() / 64f;
                    buildCells(img, Math.max(1, Math.round(k)), Math.round(12 * k), Math.round(1 * k), Math.round(10 * k), Math.round(16 * k));
                }
            }
            type = t;
        } catch (Exception e) {
            type = ""; cells.clear();
        }
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
    }

    private static double num(JsonObject o, String k, double def) {
        JsonElement e = o.get(k);
        try { return e != null && e.isJsonPrimitive() ? e.getAsDouble() : def; } catch (Exception ex) { return def; }
    }

    private static float[] rgb(JsonElement e, float[] def) {
        if (e == null || !e.isJsonArray()) return def;
        JsonArray a = e.getAsJsonArray();
        if (a.size() < 3) return def;
        return new float[]{a.get(0).getAsFloat() / 255f, a.get(1).getAsFloat() / 255f, a.get(2).getAsFloat() / 255f};
    }

    /** Режет область картинки на блоки bs×bs и берёт средний цвет (с учётом прозрачности). */
    private static void buildCells(BufferedImage img, int bs, int ox, int oy, int w, int h) {
        texW = w; texH = h;
        for (int by = 0; by < h; by += bs) {
            for (int bx = 0; bx < w; bx += bs) {
                double r = 0, g = 0, b = 0, a = 0; int n = 0;
                for (int y = by; y < Math.min(h, by + bs); y++) {
                    for (int x = bx; x < Math.min(w, bx + bs); x++) {
                        int px = ox + x, py = oy + y;
                        if (px >= img.getWidth() || py >= img.getHeight()) continue;
                        int c = img.getRGB(px, py), al = c >>> 24;
                        n++;
                        if (al == 0) continue;
                        double k = al / 255.0;
                        r += (c >> 16 & 255) * k; g += (c >> 8 & 255) * k; b += (c & 255) * k; a += k;
                    }
                }
                if (n == 0 || a / n < 0.3) continue;
                cells.add(new Cell(bx, by, Math.min(w, bx + bs), Math.min(h, by + bs),
                    (float) (r / a / 255), (float) (g / a / 255), (float) (b / a / 255), (float) Math.min(1.0, a / n * 1.15)));
            }
        }
    }

    // ---------- рендер ----------
    static void render(WorldRenderContext context) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        poll();
        if (type.isEmpty()) return;
        Player p = mc.player;
        if (p.isSpectator() || p.isInvisible()) return;
        if (mc.options.getCameraType().isFirstPerson()) return;   // от первого лица камера внутри модели
        if ((type.equals("wings") || type.equals("cape")) && cells.isEmpty()) return;

        float pt = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        Vec3 cam = context.worldState().cameraRenderState.pos;
        Vec3 pos = p.getPosition(pt);
        double yaw = Math.toRadians(Mth.rotLerp(pt, p.yBodyRotO, p.yBodyRot));
        double sn = Math.sin(yaw), cs = Math.cos(yaw);
        // вперёд = (-sin, 0, cos); вправо = (-cos, 0, -sin); назад = (sin, 0, -cos)
        double bx = sn, bz = -cs, rx = -cs, rz = -sn;
        double drop = p.isCrouching() ? 0.3 : 0.0;
        double t = (System.currentTimeMillis() % 100000L) / 1000.0;

        PoseStack matrices = context.matrices();
        matrices.pushPose();
        matrices.translate(-cam.x, -cam.y, -cam.z);
        BufferBuilder v = HitFx.buf();
        Matrix4fc m = matrices.last().pose();
        double[] f = {pos.x, pos.y - drop, pos.z, bx, bz, rx, rz};
        switch (type) {
            case "wings" -> wings(m, v, f, t, p.isCrouching());
            case "cape" -> cape(m, v, f, t, p.isCrouching());
            case "halo" -> halo(m, v, f, t);
            case "hat" -> hat(m, v, f, t, p, pt);
            default -> { }
        }
        matrices.popPose();
        HitFx.draw(mc);
    }

    /** Точка в мире: базовая позиция + назад*b + вправо*r + вверх*h. */
    private static float[] pt(double[] f, double back, double right, double up) {
        return new float[]{(float) (f[0] + f[3] * back + f[5] * right), (float) (f[1] + up), (float) (f[2] + f[4] * back + f[6] * right)};
    }

    /** Четырёхугольник, видимый с обеих сторон (рисуем в обоих порядках обхода). */
    private static void quad(Matrix4fc m, BufferBuilder v, float[] a, float[] b, float[] c, float[] d,
                             float r, float g, float bl, float al) {
        v.addVertex(m, a[0], a[1], a[2]).setColor(r, g, bl, al); v.addVertex(m, b[0], b[1], b[2]).setColor(r, g, bl, al);
        v.addVertex(m, c[0], c[1], c[2]).setColor(r, g, bl, al); v.addVertex(m, d[0], d[1], d[2]).setColor(r, g, bl, al);
        v.addVertex(m, d[0], d[1], d[2]).setColor(r, g, bl, al); v.addVertex(m, c[0], c[1], c[2]).setColor(r, g, bl, al);
        v.addVertex(m, b[0], b[1], b[2]).setColor(r, g, bl, al); v.addVertex(m, a[0], a[1], a[2]).setColor(r, g, bl, al);
    }

    // ---------- крылья ----------
    private static void wings(Matrix4fc m, BufferBuilder v, double[] f, double t, boolean sneak) {
        if (cells.isEmpty()) return;
        double base = num(params, "base", 16), amp = num(params, "amp", 14), freq = num(params, "freq", 3);
        double phi = Math.toRadians(base + amp * Math.sin(t * freq) + (sneak ? 12 : 0));
        double span = 1.25, hgt = span * texH / texW;           // размер крыла в блоках
        double rootY = 1.36, rootBack = 0.17;                   // плечо на спине
        double cp = Math.cos(phi), sp = Math.sin(phi);
        for (int side = -1; side <= 1; side += 2) {
            for (Cell c : cells) {
                float[][] q = new float[4][];
                double[][] uv = {{c.x0(), c.y0()}, {c.x1(), c.y0()}, {c.x1(), c.y1()}, {c.x0(), c.y1()}};
                for (int i = 0; i < 4; i++) {
                    double u = uv[i][0] / texW * span;                       // наружу от спины
                    double dy = rootY - (uv[i][1] / texH - 0.3) * hgt;        // корень пера на 30% высоты текстуры
                    q[i] = pt(f, rootBack + u * sp, side * (0.08 + u * cp), dy);
                }
                quad(m, v, q[0], q[1], q[2], q[3], c.r(), c.g(), c.b(), c.a());
            }
        }
    }

    // ---------- плащ ----------
    private static void cape(Matrix4fc m, BufferBuilder v, double[] f, double t, boolean sneak) {
        if (cells.isEmpty()) return;
        double ang = Math.toRadians((sneak ? 22 : 7) + 3 * Math.sin(t * 1.6));
        double wBlocks = 0.625, hBlocks = 1.0, topY = sneak ? 1.42 : 1.44;
        double ca = Math.cos(ang), sa = Math.sin(ang);
        for (Cell c : cells) {
            float[][] q = new float[4][];
            double[][] uv = {{c.x0(), c.y0()}, {c.x1(), c.y0()}, {c.x1(), c.y1()}, {c.x0(), c.y1()}};
            for (int i = 0; i < 4; i++) {
                double side = (uv[i][0] / texW - 0.5) * wBlocks;
                double down = uv[i][1] / texH * hBlocks;
                q[i] = pt(f, 0.15 + down * sa, -side, topY - down * ca);
            }
            quad(m, v, q[0], q[1], q[2], q[3], c.r(), c.g(), c.b(), c.a());
        }
    }

    // ---------- нимб ----------
    private static void halo(Matrix4fc m, BufferBuilder v, double[] f, double t) {
        float[] c = rgb(params.get("c"), new float[]{1f, 0.8f, 0.24f}), k = rgb(params.get("k"), new float[]{1f, 0.97f, 0.8f});
        double y = 2.02 + 0.025 * Math.sin(t * 2.0), r0 = 0.24, r1 = 0.33;
        int n = 36;
        for (int i = 0; i < n; i++) {
            double a0 = Math.PI * 2 * i / n, a1 = Math.PI * 2 * (i + 1) / n;
            float pulse = (float) (0.5 + 0.5 * Math.sin(t * 3 + i * 0.35));
            float r = c[0] + (k[0] - c[0]) * pulse * 0.6f, g = c[1] + (k[1] - c[1]) * pulse * 0.6f, b = c[2] + (k[2] - c[2]) * pulse * 0.6f;
            float[] p0 = pt(f, Math.cos(a0) * r0, Math.sin(a0) * r0, y), p1 = pt(f, Math.cos(a0) * r1, Math.sin(a0) * r1, y);
            float[] p2 = pt(f, Math.cos(a1) * r1, Math.sin(a1) * r1, y), p3 = pt(f, Math.cos(a1) * r0, Math.sin(a1) * r0, y);
            quad(m, v, p0, p1, p2, p3, r, g, b, 0.9f);
        }
    }

    // ---------- шляпа ----------
    private static float[] mix(float[] a, float[] b, float k) {
        return new float[]{a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k, a[2] + (b[2] - a[2]) * k};
    }

    // Форма и кольца шляпы совпадают с лаунчером (index.html: const HAT / hatUp / hatRow). Менять только вместе.
    private static final double HAT_R = 0.66, HAT_EDGE_Y = 1.855, HAT_H = 0.27, HAT_DROOP = 0.035, HAT_PIVOT = 1.4;
    /** Границы колец по доле радиуса и тон каждого кольца: 0 — тёмная основа, 1 — светлое кольцо. */
    private static final double[] HAT_S = {0, 0.12, 0.22, 0.32, 0.42, 0.52, 0.62, 0.72, 0.82, 0.92, 0.965, 1};
    private static final double[] HAT_B = {0, 0.10, 0.45, 0.95, 0.60, 0.12, 0.45, 0.90, 0.40, 0.06, 0.85};

    /** Высота профиля над краем полей на доле радиуса s: конус с вогнутым склоном и провисающим краем. */
    private static double hatUp(double s) {
        double d = Math.max(0, (s - 0.82) / 0.18);
        return HAT_H * Math.pow(1 - s, 1.2) - HAT_DROOP * d * d;
    }

    /** Волна света: гребень идёт от макушки к краю (o — сдвиг второго, слабого гребня). */
    private static double hatWave(double s, double t, double swp, double o) {
        double d = s - ((t * swp + o) % 1);
        d -= Math.round(d);
        return Math.exp(-(d / 0.1) * (d / 0.1));
    }

    /** Цвет {r, g, b, a} кольца на доле радиуса s: палитра шляпы с переливом и волной на тёмной основе. */
    private static float[] hatCol(List<float[]> pal, float[] wv, double spread, double spd, double swp, double al, double dk,
                                  double s, double tone, double t) {
        double u = ((s * spread - t * spd) % 1 + 1) % 1 * pal.size();
        int i0 = (int) Math.floor(u);
        float[] ring = mix(pal.get(i0 % pal.size()), pal.get((i0 + 1) % pal.size()), (float) (u - i0));
        double crest = Math.min(1, hatWave(s, t, swp, 0) + 0.45 * hatWave(s, t, swp, 0.5));
        float[] base = {(float) (ring[0] * dk), (float) (ring[1] * dk), (float) (ring[2] * dk)};
        float[] c = mix(mix(base, ring, (float) Math.min(1, tone + 0.35 * crest)), wv, (float) (0.55 * crest));
        return new float[]{c[0], c[1], c[2], (float) Math.min(0.98, al + 0.08 * crest)};
    }

    /** Точка шляпы в мире с учётом наклона головы: поворот вокруг шеи (HAT_PIVOT) на pitch (cp = cos, sp = sin; вниз — плюс). */
    private static float[] ht(double[] fh, double back, double right, double y, double cp, double sp) {
        double fwd = -back, up = y - HAT_PIVOT;
        double up2 = up * cp - fwd * sp, fwd2 = fwd * cp + up * sp;
        return pt(fh, -fwd2, right, HAT_PIVOT + up2);
    }

    private static void hat(Matrix4fc m, BufferBuilder v, double[] f, double t, Player p, float partial) {
        List<float[]> pal = new ArrayList<>();
        if (params.has("pal") && params.get("pal").isJsonArray())
            for (JsonElement e : params.getAsJsonArray("pal")) pal.add(rgb(e, new float[]{1, 1, 1}));
        if (pal.isEmpty()) pal.add(new float[]{1, 1, 1});
        float[] wv = rgb(params.get("wv"), new float[]{1, 1, 1});
        double spread = num(params, "spread", 1), spd = num(params, "spd", 0.07), swp = num(params, "swp", 0.3);
        double al = num(params, "al", 0.92), dk = num(params, "dk", 0.2);
        int n = (int) Math.max(8, Math.min(48, num(params, "segments", 20)));

        // шляпа сидит на голове: поворачивается вместе с ней и наклоняется, когда игрок смотрит вниз/вверх
        double hy = Math.toRadians(Mth.rotLerp(partial, p.yHeadRotO, p.yHeadRot));
        double[] fh = {f[0], f[1], f[2], Math.sin(hy), -Math.cos(hy), -Math.cos(hy), -Math.sin(hy)};
        double pitch = Math.toRadians(Math.max(-90, Math.min(90, p.getXRot())));
        double cp = Math.cos(pitch), sp = Math.sin(pitch);

        for (int j = 0; j < HAT_S.length - 1; j++) {
            double s0 = HAT_S[j], s1 = HAT_S[j + 1];
            float[] c = hatCol(pal, wv, spread, spd, swp, al, dk, (s0 + s1) / 2, HAT_B[j], t);
            double r0 = HAT_R * s0, r1 = HAT_R * s1;
            double y0 = HAT_EDGE_Y + hatUp(s0), y1 = HAT_EDGE_Y + hatUp(s1);
            for (int i = 0; i < n; i++) {
                double a0 = Math.PI * 2 * i / n, a1 = Math.PI * 2 * (i + 1) / n;
                float sh = i % 2 == 0 ? 1f : 0.88f;   // чередование граней — «гранёный» вид
                quad(m, v,
                    ht(fh, Math.cos(a0) * r0, Math.sin(a0) * r0, y0, cp, sp), ht(fh, Math.cos(a0) * r1, Math.sin(a0) * r1, y1, cp, sp),
                    ht(fh, Math.cos(a1) * r1, Math.sin(a1) * r1, y1, cp, sp), ht(fh, Math.cos(a1) * r0, Math.sin(a1) * r0, y0, cp, sp),
                    c[0] * sh, c[1] * sh, c[2] * sh, c[3]);
            }
        }

        // шарик на макушке: вытянутый эллипсоид
        float[] kc = mix(hatCol(pal, wv, spread, spd, swp, al, dk, 0.02, 1.0, t), new float[]{1, 1, 1}, 0.3f);
        double ky = HAT_EDGE_Y + hatUp(0) + 0.03, kr = 0.05, kv = 0.065;
        int slices = 8, stacks = 4;
        for (int k = 0; k < stacks; k++) {
            double l0 = -Math.PI / 2 + Math.PI * k / stacks, l1 = -Math.PI / 2 + Math.PI * (k + 1) / stacks;
            float sh = 0.8f + 0.2f * (float) (k + 1) / stacks;   // низ темнее, верх светлее
            for (int i = 0; i < slices; i++) {
                double a0 = Math.PI * 2 * i / slices, a1 = Math.PI * 2 * (i + 1) / slices;
                quad(m, v,
                    ht(fh, Math.cos(a0) * Math.cos(l0) * kr, Math.sin(a0) * Math.cos(l0) * kr, ky + Math.sin(l0) * kv, cp, sp),
                    ht(fh, Math.cos(a0) * Math.cos(l1) * kr, Math.sin(a0) * Math.cos(l1) * kr, ky + Math.sin(l1) * kv, cp, sp),
                    ht(fh, Math.cos(a1) * Math.cos(l1) * kr, Math.sin(a1) * Math.cos(l1) * kr, ky + Math.sin(l1) * kv, cp, sp),
                    ht(fh, Math.cos(a1) * Math.cos(l0) * kr, Math.sin(a1) * Math.cos(l0) * kr, ky + Math.sin(l0) * kv, cp, sp),
                    kc[0] * sh, kc[1] * sh, kc[2] * sh, 1f);
            }
        }
    }
}
