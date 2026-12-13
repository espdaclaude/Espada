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
            case "hat" -> hat(m, v, f, t);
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

    private static void hat(Matrix4fc m, BufferBuilder v, double[] f, double t) {
        List<float[]> pal = new ArrayList<>();
        if (params.has("pal") && params.get("pal").isJsonArray())
            for (JsonElement e : params.getAsJsonArray("pal")) pal.add(rgb(e, new float[]{1, 1, 1}));
        if (pal.isEmpty()) pal.add(new float[]{1, 1, 1});
        float[] wv = rgb(params.get("wv"), new float[]{1, 1, 1});
        double spread = num(params, "spread", 1), spd = num(params, "spd", 0.07), swp = num(params, "swp", 0.3), al = num(params, "al", 0.6);
        int n = (int) Math.max(8, Math.min(48, num(params, "segments", 24))), rows = 6;
        double rBase = 0.46, yBase = 1.93, yTop = 2.2;
        for (int j = 0; j < rows; j++) {
            double s0 = (double) j / rows, s1 = (double) (j + 1) / rows, sm = (s0 + s1) / 2;
            double u = ((sm * spread - t * spd) % 1 + 1) % 1 * pal.size();
            int i0 = (int) Math.floor(u);
            float[] col = mix(pal.get(i0 % pal.size()), pal.get((i0 + 1) % pal.size()), (float) (u - i0));
            double d = sm - ((t * swp) % 1); d -= Math.round(d);
            double crest = Math.exp(-(d / 0.1) * (d / 0.1));
            col = mix(col, wv, (float) (0.72 * Math.min(1, crest)));
            float a = (float) Math.min(0.96, al + 0.32 * crest);
            for (int i = 0; i < n; i++) {
                double a0 = Math.PI * 2 * i / n, a1 = Math.PI * 2 * (i + 1) / n;
                double r0 = s0 * rBase, r1 = s1 * rBase, y0 = yTop - s0 * (yTop - yBase), y1 = yTop - s1 * (yTop - yBase);
                quad(m, v, pt(f, Math.cos(a0) * r0, Math.sin(a0) * r0, y0), pt(f, Math.cos(a0) * r1, Math.sin(a0) * r1, y1),
                    pt(f, Math.cos(a1) * r1, Math.sin(a1) * r1, y1), pt(f, Math.cos(a1) * r0, Math.sin(a1) * r0, y0),
                    col[0], col[1], col[2], a);
            }
        }
    }
}
