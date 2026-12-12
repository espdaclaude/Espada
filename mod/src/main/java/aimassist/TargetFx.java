package aimassist;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Эмблемы на цели: когда вы бьёте игрока, перед его грудью появляется компактная анимированная эмблема
 * (круг, квадрат, гексагон, ромб) с мягким свечением, повёрнутая к камере. Каждый удар продлевает метку и даёт лёгкий «толчок»;
 * через fxHold секунд после последнего удара эмблема плавно гаснет.
 * Координаты — в блоках относительно цели: x от центра (вправо), y от ног (вверх); центр эмблемы на высоте CY.
 * Те же эмблемы нарисованы в предпросмотре лаунчера (launcher/index.html, функция draw) — держите их в синхроне.
 */
public class TargetFx {
    static final String[] IDS = {"radar", "ripple", "lock", "hex", "orbit", "diamond", "scansq"};
    static final String[] NAMES = {"Радар", "Волны", "Захват", "Гексагон", "Орбита", "Ромб", "Скан-квадрат"};
    static final double OFF = 0.55;   // эмблема парит перед телом: вынесена к камере от центра тела
    static final double CY = 1.05;    // высота центра эмблемы (грудь)
    static final double R = 0.40;     // базовый радиус эмблемы
    static final double TAU = Math.PI * 2;

    /** Палитры эмблем (режим «Разноцветные»): цвет плавно переливается по кругу палитры. */
    static final int[][] PALS = {
        {0x3DFF9A, 0x3DE1FF, 0x7A8BFF},   // радар
        {0x36D6FF, 0x8A5CFF, 0xFF5CD0},   // волны
        {0xFF5470, 0xFFB03D, 0xFFE23D},   // захват
        {0xFFB347, 0xFF4FA3, 0x7A5CFF},   // гексагон
        {0x4D8DFF, 0x3DFFE0, 0xB6FF4D},   // орбита
        {0xFF4FA3, 0xA35CFF, 0x4DC8FF},   // ромб
        {0x6DFF6A, 0x35F0FF, 0xFFF23D}    // скан-квадрат
    };

    static int index(String id) {
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(id)) return i;
        return 0;
    }
    static String name(String id) { return NAMES[index(id)]; }
    static String next(String id) { return IDS[(index(id) + 1) % IDS.length]; }

    static int parse(String hex) { return HitFx.parseRgb(hex); }

    static double frac(double x) { return x - Math.floor(x); }
    static double easeOutBack(double x) {
        double c1 = 1.70158, c3 = c1 + 1, y = x - 1;
        return 1 + c3 * y * y * y + c1 * y * y;
    }

    // ---------- метки после удара ----------
    /** Метки: id сущности → {время последнего удара, начало появления, время последнего удара для «толчка»}. */
    static final Map<Integer, long[]> tags = new ConcurrentHashMap<>();

    static long holdMs() { return (long) (Mth.clamp(Aim.cfg.fxHold, 1.0, 60.0) * 1000); }

    /** Вызывается, когда вы бьёте сущность: ставит (или продлевает) метку на игроке. */
    static void onHit(Entity e) {
        if (!(e instanceof Player)) return;
        long now = System.currentTimeMillis();
        long[] v = tags.get(e.getId());
        if (v == null || now - v[0] > holdMs()) tags.put(e.getId(), new long[]{now, now, now});
        else { v[0] = now; v[2] = now; }
    }

    // ---------- рендер ----------
    static void render(WorldRenderContext context) {
        Aim.Cfg cfg = Aim.cfg;
        if (!cfg.targetFx || tags.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || !Aim.allowed(mc)) return;

        long now = System.currentTimeMillis(), hold = holdMs();
        float pt = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        Vec3 cam = context.worldState().cameraRenderState.pos;
        double t = (now % 100000L) / 1000.0;
        float alpha = (float) Mth.clamp(cfg.fxAlpha, 0.1, 1.0);

        PoseStack matrices = context.matrices();
        matrices.pushPose();
        matrices.translate(-cam.x, -cam.y, -cam.z);
        boolean any = false;
        var it = tags.entrySet().iterator();
        while (it.hasNext()) {
            var en = it.next();
            long[] v = en.getValue();
            long left = hold - (now - v[0]);
            Entity ent = mc.level.getEntity(en.getKey());
            if (left <= 0 || (ent != null && (!ent.isAlive() || ent.isRemoved()))) { it.remove(); continue; }
            if (!(ent instanceof Player tg) || tg == mc.player || tg.isSpectator()) continue;

            Vec3 pos = tg.getPosition(pt);
            double dx = cam.x - pos.x, dz = cam.z - pos.z, len = Math.sqrt(dx * dx + dz * dz);
            if (len < 1e-3) { dx = 0; dz = 1; len = 1; }
            dx /= len; dz /= len;

            double ap = Mth.clamp((now - v[1]) / 420.0, 0.0, 1.0);        // появление
            double kick = 1 + 0.2 * Math.exp(-(now - v[2]) / 1000.0 * 8); // «толчок» при каждом ударе
            double fade = Mth.clamp(left / 1000.0, 0.0, 1.0);             // плавное исчезание в последнюю секунду

            // правый вектор зрителя = (dz, 0, -dx); плоскость вынесена к камере на OFF
            Em e = new Em(matrices.last().pose(), HitFx.buf(), pos.x + dx * OFF, pos.y, pos.z + dz * OFF, dz, -dx);
            e.base = parse(cfg.fxColor);
            e.rainbow = cfg.fxRainbow;
            e.multi = cfg.fxMulti;
            e.pal = PALS[index(cfg.fxPattern)];
            e.t = t;
            e.alpha = alpha * (float) (Math.min(1.0, ap * 3) * fade);
            e.sc = (0.45 + 0.55 * easeOutBack(ap)) * kick * Mth.clamp(0.8 + len * 0.1, 1.0, 2.0);
            drawEmblem(e, index(cfg.fxPattern));
            any = true;
        }
        matrices.popPose();
        if (any) HitFx.draw(mc);
    }

    // ---------- эмблемы ----------

    /** Рисует подложку и саму эмблему с номером i (порядок как в IDS). */
    static void drawEmblem(Em e, int i) {
        plate(e, i);
        e.glow = true;
        switch (i) {
            case 0 -> radar(e);
            case 1 -> ripple(e);
            case 2 -> lock(e);
            case 3 -> hex(e);
            case 4 -> orbit(e);
            case 5 -> diamond(e);
            default -> scansq(e);
        }
    }

    /** Тёмная полупрозрачная подложка в форме эмблемы: цвета читаются на любой одежде, эмблема выглядит наложенной поверх модели. */
    static void plate(Em e, int i) {
        e.glow = false;
        e.colorRgb(0x05060D, e.alpha * 0.55f);
        switch (i) {
            case 0, 4 -> e.wedge(0, CY, R * 1.12, 0, TAU, 40);
            case 1 -> e.wedge(0, CY, R + 0.06, 0, TAU, 40);
            case 2 -> e.rect(-0.38, CY - 0.38, 0.38, CY + 0.38);
            case 3 -> e.wedge(0, CY, R * 1.08, Math.PI / 6, Math.PI / 6 + TAU, 6);
            case 5 -> e.wedge(0, CY, R + 0.04, 0, TAU, 4);
            default -> e.rect(-0.37, CY - 0.37, 0.37, CY + 0.37);
        }
    }

    /** Круг-радар: вращающийся луч со шлейфом, деления по краю, метки «целей», которые вспыхивают при проходе луча. */
    static void radar(Em e) {
        double A = e.alpha, t = e.t;
        e.glow = false;
        e.color((float) (A * .50), 0.5);
        e.circle(0, CY, R, 0.012, 56); e.circle(0, CY, R * .66, 0.007, 48); e.circle(0, CY, R * .33, 0.007, 40);
        e.line(-R, CY, R, CY, 0.006); e.line(0, CY - R, 0, CY + R, 0.006);
        e.color((float) (A * .80), 0.5);
        for (int i = 0; i < 24; i++) {
            double a = i * TAU / 24, l = i % 6 == 0 ? 0.05 : 0.025, r0 = R + 0.014;
            e.line(Math.cos(a) * r0, CY + Math.sin(a) * r0, Math.cos(a) * (r0 + l), CY + Math.sin(a) * (r0 + l), 0.008);
        }
        e.glow = true;
        double sw = -t * 2.4;
        int N = 18;
        for (int k = 0; k < N; k++) {
            double a0 = sw + k * 0.085;
            e.color((float) (A * .38 * Math.pow(1 - (double) k / N, 1.6)), a0 * .45);
            e.wedge(0, CY, R, a0, a0 + 0.09, 3);
        }
        e.color((float) A, sw * .45);
        e.line(0, CY, Math.cos(sw) * R, CY + Math.sin(sw) * R, 0.016);
        double[][] blips = {{0.9, 0.62}, {-2.2, 0.38}, {3.6, 0.8}};
        for (double[] b : blips) {
            double d = (((b[0] - sw) % TAU) + TAU) % TAU, k = Math.max(0, 1 - d / (TAU * .8));
            e.color((float) (A * k * k), b[0] * .45);
            e.dot(Math.cos(b[0]) * R * b[1], CY + Math.sin(b[0]) * R * b[1], 0.03);
        }
        e.color((float) A, 0);
        e.dot(0, CY, 0.022);
    }

    /** Круг с волнами: от центра расходятся затухающие кольца, по краю вращаются дуги, в центре «дышит» точка. */
    static void ripple(Em e) {
        double A = e.alpha, t = e.t;
        for (int i = 0; i < 4; i++) {
            double p = frac(t * .55 + i / 4.0), r = 0.06 + p * (R - 0.06);
            e.color((float) (A * Math.pow(1 - p, 1.4)), p);
            e.circle(0, CY, r, 0.010 + 0.016 * (1 - p), 48);
        }
        e.glow = false;
        e.color((float) (A * .50), 0.5);
        e.circle(0, CY, R + 0.03, 0.007, 56);
        e.glow = true;
        for (int i = 0; i < 8; i++) {
            double a0 = t * .6 + i * Math.PI / 4;
            e.color((float) (A * .75), a0 * .45);
            e.arc(0, CY, R + 0.03, a0, a0 + 0.46, 0.018, 8);
        }
        e.color((float) A, 0);
        e.dot(0, CY, 0.035 + 0.012 * Math.sin(t * 5));
    }

    /** Квадрат-захват: уголки слетаются к центру и «защёлкиваются» со вспышкой; внутри вращается ромб. */
    static void lock(Em e) {
        double A = e.alpha, t = e.t, S = 0.35, L = 0.13;
        double ph = (t % 1.7) / 1.7;
        double s = ph < 0.5 ? 1 + 0.5 * Math.pow(1 - ph / 0.5, 3) : 1.0;
        double flash = ph >= 0.5 && ph < 0.8 ? 1 - (ph - 0.5) / 0.3 : 0;
        double d = S * s;
        e.glow = false;
        e.color((float) (A * .50), CY);
        e.line(-S, CY - S, S, CY - S, 0.007); e.line(-S, CY + S, S, CY + S, 0.007);
        e.line(-S, CY - S, -S, CY + S, 0.007); e.line(S, CY - S, S, CY + S, 0.007);
        e.color((float) (A * .16 * flash), CY);
        e.rect(-S, CY - S, S, CY + S);
        e.glow = true;
        e.color((float) Math.min(1, A * (0.8 + 0.2 * flash)), CY);
        for (int sx = -1; sx <= 1; sx += 2)
            for (int sy = -1; sy <= 1; sy += 2) {
                double cx = sx * d, cy = CY + sy * d;
                e.line(cx, cy, sx * (d - L), cy, 0.026);
                e.line(cx, cy, cx, CY + sy * (d - L), 0.026);
            }
        e.color((float) (A * .8), CY);
        e.line(d + 0.03, CY, d + 0.08, CY, 0.012); e.line(-d - 0.03, CY, -d - 0.08, CY, 0.012);
        e.line(0, CY + d + 0.03, 0, CY + d + 0.08, 0.012); e.line(0, CY - d - 0.03, 0, CY - d - 0.08, 0.012);
        e.color((float) (A * .85), CY);
        e.poly(0, CY, 0.085, 4, t * 1.6, 0.012);
        e.dot(0, CY, 0.018);
    }

    /** Гексагон: по граням бежит подсветка, внутри в разные стороны вращаются шестиугольник и треугольник. */
    static void hex(Em e) {
        double A = e.alpha, t = e.t, rot = Math.PI / 6;
        for (int i = 0; i < 6; i++) {
            double a0 = rot + i * Math.PI / 3, a1 = a0 + Math.PI / 3;
            double p = frac(t * .6 - i / 6.0), k = 0.3 + 0.7 * Math.exp(-p * 3.2);
            e.color((float) (A * k), a0 * .45);
            e.line(Math.cos(a0) * R, CY + Math.sin(a0) * R, Math.cos(a1) * R, CY + Math.sin(a1) * R, 0.022);
        }
        e.color((float) (A * .9), 0.3);
        for (int i = 0; i < 6; i++) {
            double a = rot + i * Math.PI / 3;
            e.dot(Math.cos(a) * R, CY + Math.sin(a) * R, 0.016);
        }
        e.color((float) (A * .75), 0.6);
        e.poly(0, CY, R * .62, 6, -t * .8, 0.012);
        e.color((float) (A * .8), 0.9);
        e.poly(0, CY, R * .34, 3, t * 1.2, 0.014);
        e.color((float) A, 0);
        e.dot(0, CY, 0.02);
    }

    /** Орбита: три кольца и три спутника с хвостами на разных скоростях и в разные стороны. */
    static void orbit(Em e) {
        double A = e.alpha, t = e.t;
        double[] rr = {R, R * .66, R * .38}, sp = {1.6, -2.3, 3.1}, ph = {0, 2, 4};
        e.glow = false;
        e.color((float) (A * .45), 0.5);
        for (double r : rr) e.circle(0, CY, r, 0.007, 56);
        e.glow = true;
        for (int i = 0; i < 3; i++) {
            double a = t * sp[i] + ph[i], dir = Math.signum(sp[i]);
            int N = 10;
            for (int k = 0; k < N; k++) {
                double a0 = a - dir * (k + 1) * 0.11, a1 = a - dir * k * 0.11;
                e.color((float) (A * 0.7 * (1 - (double) k / N)), a0 * .45);
                e.arc(0, CY, rr[i], a0, a1, 0.016 * (1 - 0.5 * k / N), 2);
            }
            e.color((float) A, a * .45);
            e.dot(Math.cos(a) * rr[i], CY + Math.sin(a) * rr[i], 0.024);
        }
        e.color((float) A, 0);
        e.dot(0, CY, 0.026 + 0.008 * Math.sin(t * 4));
        e.glow = false;
        e.color((float) (A * .4), 0);
        e.circle(0, CY, 0.06 + 0.01 * Math.sin(t * 4), 0.008, 24);
        e.glow = true;
    }

    /** Ромб: ромбы расширяются от центра и гаснут, вершины пульсируют точками, внутри вращается квадрат. */
    static void diamond(Em e) {
        double A = e.alpha, t = e.t, D = R + 0.02;
        e.color((float) (A * .9), 0.4);
        e.poly(0, CY, D, 4, 0, 0.022);
        for (int i = 0; i < 3; i++) {
            double p = frac(t * .5 + i / 3.0), sz = D * (0.2 + 0.8 * p);
            e.color((float) (A * .8 * Math.pow(1 - p, 1.3)), p);
            e.poly(0, CY, sz, 4, 0, 0.012);
        }
        for (int i = 0; i < 4; i++) {
            double a = i * Math.PI / 2, ca = Math.cos(a), sa = Math.sin(a);
            e.color((float) A, a * .45);
            e.dot(ca * D, CY + sa * D, 0.022 * (1 + 0.3 * Math.sin(t * 4 + i)));
            e.line(ca * (D - 0.02), CY + sa * (D - 0.02), ca * (D - 0.09), CY + sa * (D - 0.09), 0.012);
        }
        e.color((float) (A * .85), 0.7);
        e.poly(0, CY, 0.06, 4, Math.PI / 4 + t * 1.5, 0.012);
        e.dot(0, CY, 0.016);
    }

    /** Скан-квадрат: линия ходит вверх-вниз со шлейфом, точки решётки вспыхивают под ней, внутри вращается квадрат. */
    static void scansq(Em e) {
        double A = e.alpha, t = e.t, S = 0.34;
        e.color((float) (A * .6), CY);
        e.line(-S, CY - S, S, CY - S, 0.018); e.line(-S, CY + S, S, CY + S, 0.018);
        e.line(-S, CY - S, -S, CY + S, 0.018); e.line(S, CY - S, S, CY + S, 0.018);
        for (int sx = -1; sx <= 1; sx += 2)
            for (int sy = -1; sy <= 1; sy += 2) e.dot(sx * S, CY + sy * S, 0.02);
        double ph = t * 2.2, off = Math.sin(ph) * (S - 0.03), dir = Math.signum(Math.cos(ph));
        if (dir == 0) dir = 1;
        e.glow = false;
        for (int i = -2; i <= 2; i++)
            for (int j = -2; j <= 2; j++) {
                double x = i * S * .42, y = CY + j * S * .42;
                double k = 0.35 + 0.65 * Math.exp(-Math.abs(y - (CY + off)) * 14);
                e.color((float) (A * k * .8), y);
                e.rect(x - 0.012, y - 0.012, x + 0.012, y + 0.012);
            }
        for (int k = 0; k < 8; k++) {
            double y = CY + off - dir * k * 0.014;
            e.color((float) (A * .5 * (1 - k / 8.0)), y);
            e.rect(-S + 0.015, y - 0.007, S - 0.015, y + 0.007);
        }
        e.glow = true;
        e.color((float) A, CY + off);
        e.line(-S + 0.01, CY + off, S - 0.01, CY + off, 0.016);
        e.color((float) (A * .6), 0.8);
        e.poly(0, CY, S * .4, 4, Math.PI / 4 + t * 1.1, 0.01);
    }

    // ---------- «рисовальщик» на плоскости цели ----------
    static final class Em {
        final Matrix4fc m;
        final BufferBuilder v;
        final double ox, oy, oz, rx, rz;
        float r, g, b, a;
        int base;
        boolean rainbow, multi;
        int[] pal;
        double thk = 1.45;      // множитель толщины линий
        boolean glow = true;   // мягкое свечение у линий и точек
        double t;
        double sc = 1;         // масштаб эмблемы относительно центра (анимация появления)
        float alpha;

        Em(Matrix4fc m, BufferBuilder v, double ox, double oy, double oz, double rx, double rz) {
            this.m = m; this.v = v; this.ox = ox; this.oy = oy; this.oz = oz; this.rx = rx; this.rz = rz;
        }

        /** Цвет с прозрачностью; в режиме «радуга» оттенок зависит от ключа k (высота/угол) и времени. */
        void color(float alpha, double k) {
            int rgb = base;
            if (rainbow) rgb = Mth.hsvToRgb((float) (((t * 0.25 + k * 0.35) % 1.0 + 1.0) % 1.0), 0.75f, 1f);
            else if (multi && pal != null) rgb = palAt(frac(t * 0.25 + k * 0.35));
            colorRgb(rgb, alpha);
        }

        /** Точка палитры x∈[0,1): плавный переход между соседними цветами, по кругу. */
        private int palAt(double x) {
            int n = pal.length;
            double f = x * n;
            int i = (int) Math.floor(f) % n;
            double u = f - Math.floor(f), w = u * u * (3 - 2 * u);
            int c0 = pal[i], c1 = pal[(i + 1) % n], out = 0;
            for (int sh = 16; sh >= 0; sh -= 8) {
                int a = c0 >> sh & 255, b = c1 >> sh & 255;
                out |= (int) Math.round(a + (b - a) * w) << sh;
            }
            return out;
        }

        void colorRgb(int rgb, float alpha) {
            r = (rgb >> 16 & 255) / 255f; g = (rgb >> 8 & 255) / 255f; b = (rgb & 255) / 255f;
            a = Mth.clamp(alpha, 0f, 1f);
        }

        private void vtx(double x, double y) {
            x *= sc; y = CY + (y - CY) * sc;
            v.addVertex(m, (float) (ox + rx * x), (float) (oy + y), (float) (oz + rz * x)).setColor(r, g, b, a);
        }

        /** Четырёхугольник; порядок вершин подбирается так, чтобы он был виден спереди (против часовой стрелки). */
        void quad(double x0, double y0, double x1, double y1, double x2, double y2, double x3, double y3) {
            double s = x0 * y1 - x1 * y0 + x1 * y2 - x2 * y1 + x2 * y3 - x3 * y2 + x3 * y0 - x0 * y3;
            if (s >= 0) { vtx(x0, y0); vtx(x1, y1); vtx(x2, y2); vtx(x3, y3); }
            else { vtx(x3, y3); vtx(x2, y2); vtx(x1, y1); vtx(x0, y0); }
        }

        void rect(double x0, double y0, double x1, double y1) { quad(x0, y0, x1, y0, x1, y1, x0, y1); }

        private void seg(double x0, double y0, double x1, double y1, double th) {
            double dx = x1 - x0, dy = y1 - y0, len = Math.sqrt(dx * dx + dy * dy);
            if (len < 1e-6) return;
            double nx = -dy / len * th / 2, ny = dx / len * th / 2;
            quad(x0 + nx, y0 + ny, x1 + nx, y1 + ny, x1 - nx, y1 - ny, x0 - nx, y0 - ny);
        }

        /** Линия; со свечением — два более широких и прозрачных слоя под основным. */
        void line(double x0, double y0, double x1, double y1, double th) {
            th *= thk;
            if (glow) {
                float a0 = a;
                a = a0 * 0.16f; seg(x0, y0, x1, y1, th * 5);
                a = a0 * 0.34f; seg(x0, y0, x1, y1, th * 2.4);
                a = a0;
            }
            seg(x0, y0, x1, y1, th);
        }

        void circle(double cx, double cy, double rad, double th, int n) { arc(cx, cy, rad, 0, TAU, th, n); }

        /** Дуга от угла a0 до a1 (радианы, против часовой), n отрезков. */
        void arc(double cx, double cy, double rad, double a0, double a1, double th, int n) {
            for (int i = 0; i < n; i++) {
                double p0 = a0 + (a1 - a0) * i / n, p1 = a0 + (a1 - a0) * (i + 1) / n;
                line(cx + Math.cos(p0) * rad, cy + Math.sin(p0) * rad, cx + Math.cos(p1) * rad, cy + Math.sin(p1) * rad, th);
            }
        }

        /** Контур правильного многоугольника (n вершин, поворот rot). */
        void poly(double cx, double cy, double rad, int n, double rot, double th) {
            for (int i = 0; i < n; i++) {
                double p0 = rot + TAU * i / n, p1 = rot + TAU * (i + 1) / n;
                line(cx + Math.cos(p0) * rad, cy + Math.sin(p0) * rad, cx + Math.cos(p1) * rad, cy + Math.sin(p1) * rad, th);
            }
        }

        /** Закрашенный сектор круга от a0 до a1. */
        void wedge(double cx, double cy, double rad, double a0, double a1, int n) {
            for (int i = 0; i < n; i++) {
                double p0 = a0 + (a1 - a0) * i / n, p1 = a0 + (a1 - a0) * (i + 1) / n;
                double x0 = cx + Math.cos(p0) * rad, y0 = cy + Math.sin(p0) * rad;
                double x1 = cx + Math.cos(p1) * rad, y1 = cy + Math.sin(p1) * rad;
                quad(cx, cy, x0, y0, x1, y1, x1, y1);
            }
        }

        void disc(double cx, double cy, double rad, int n) { wedge(cx, cy, rad, 0, TAU, n); }

        /** Светящаяся точка: ореол из двух слоёв и яркое ядро. */
        void dot(double cx, double cy, double rad) {
            if (glow) {
                float a0 = a;
                a = a0 * 0.16f; disc(cx, cy, rad * 2.6, 14);
                a = a0 * 0.34f; disc(cx, cy, rad * 1.7, 14);
                a = a0;
            }
            disc(cx, cy, rad, 14);
        }
    }
}
