package aimassist;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

import java.util.Map;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentHashMap;

/** Подсветка удара: цветная переливающаяся оболочка вокруг игрока, по которому вы попали. */
public class HitFx {
    static final Map<Integer, Long> hits = new ConcurrentHashMap<>();
    static final RenderPipeline PIPE = RenderPipelines.DEBUG_FILLED_BOX;

    private static final ByteBufferBuilder allocator = new ByteBufferBuilder(RenderType.SMALL_BUFFER_SIZE);
    private static BufferBuilder buffer;
    private static final Vector4f COLOR_MODULATOR = new Vector4f(1f, 1f, 1f, 1f);
    private static final Vector3f MODEL_OFFSET = new Vector3f();
    private static final Matrix4f TEXTURE_MATRIX = new Matrix4f();
    private static MappableRingBuffer vertexBuffer;

    /** Вызывается, когда вы бьёте сущность. */
    static void onAttack(Entity e) {
        if (e instanceof Player) hits.put(e.getId(), System.currentTimeMillis());
    }

    static int parseRgb(String hex) {
        try { return Integer.parseInt(hex.replace("#", "").trim(), 16) & 0xFFFFFF; } catch (Exception ex) { return 0xFF3D6E; }
    }

    /** Событие мира: собираем коробки вокруг недавно побитых игроков и рисуем. */
    static void render(WorldRenderContext context) {
        Aim.Cfg cfg = Aim.cfg;
        if (!cfg.hitFx || hits.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;

        long now = System.currentTimeMillis();
        long dur = Math.max(200, cfg.hitDuration);
        float pt = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        int base = parseRgb(cfg.hitColor);
        float br = (base >> 16 & 255) / 255f, bg = (base >> 8 & 255) / 255f, bb = (base & 255) / 255f;

        PoseStack matrices = context.matrices();
        Vec3 camera = context.worldState().cameraRenderState.pos;
        matrices.pushPose();
        matrices.translate(-camera.x, -camera.y, -camera.z);

        boolean any = false;
        var it = hits.entrySet().iterator();
        while (it.hasNext()) {
            var en = it.next();
            Entity e = mc.level.getEntity(en.getKey());
            long age = now - en.getValue();
            if (e == null || !e.isAlive() || age > dur) { it.remove(); continue; }

            float r, g, b;
            if ("rainbow".equals(cfg.hitMode)) {
                int rgb = Mth.hsvToRgb(((now % 2400L) / 2400f + en.getKey() * 0.07f) % 1f, 0.75f, 1f);
                r = (rgb >> 16 & 255) / 255f; g = (rgb >> 8 & 255) / 255f; b = (rgb & 255) / 255f;
            } else { // переливание от выбранного цвета к его светлому оттенку
                float k = 0.5f + 0.5f * (float) Math.sin(now / 130.0);
                r = br + (1 - br) * 0.55f * k; g = bg + (1 - bg) * 0.55f * k; b = bb + (1 - bb) * 0.55f * k;
            }
            float fade = age > dur * 0.7 ? 1f - (float) (age - dur * 0.7) / (float) (dur * 0.3) : 1f;
            float a = (float) Mth.clamp(cfg.hitAlpha, 0.05, 0.9) * fade * (0.8f + 0.2f * (float) Math.sin(now / 90.0));

            Vec3 pos = e.getPosition(pt);
            float hw = e.getBbWidth() / 2f + 0.05f, h = e.getBbHeight() + 0.05f;
            if (buffer == null)
                buffer = new BufferBuilder(allocator, PIPE.getVertexFormatMode(), PIPE.getVertexFormat());
            filledBox(matrices.last().pose(), buffer,
                (float) pos.x - hw, (float) pos.y - 0.02f, (float) pos.z - hw,
                (float) pos.x + hw, (float) pos.y + h, (float) pos.z + hw, r, g, b, a);
            any = true;
        }
        matrices.popPose();

        if (any && buffer != null) draw(mc);
    }

    private static void filledBox(Matrix4fc m, BufferBuilder v, float x0, float y0, float z0, float x1, float y1, float z1,
                                  float r, float g, float b, float a) {
        v.addVertex(m, x0, y0, z1).setColor(r, g, b, a); v.addVertex(m, x1, y0, z1).setColor(r, g, b, a);
        v.addVertex(m, x1, y1, z1).setColor(r, g, b, a); v.addVertex(m, x0, y1, z1).setColor(r, g, b, a); // перед
        v.addVertex(m, x1, y0, z0).setColor(r, g, b, a); v.addVertex(m, x0, y0, z0).setColor(r, g, b, a);
        v.addVertex(m, x0, y1, z0).setColor(r, g, b, a); v.addVertex(m, x1, y1, z0).setColor(r, g, b, a); // зад
        v.addVertex(m, x0, y0, z0).setColor(r, g, b, a); v.addVertex(m, x0, y0, z1).setColor(r, g, b, a);
        v.addVertex(m, x0, y1, z1).setColor(r, g, b, a); v.addVertex(m, x0, y1, z0).setColor(r, g, b, a); // лево
        v.addVertex(m, x1, y0, z1).setColor(r, g, b, a); v.addVertex(m, x1, y0, z0).setColor(r, g, b, a);
        v.addVertex(m, x1, y1, z0).setColor(r, g, b, a); v.addVertex(m, x1, y1, z1).setColor(r, g, b, a); // право
        v.addVertex(m, x0, y1, z1).setColor(r, g, b, a); v.addVertex(m, x1, y1, z1).setColor(r, g, b, a);
        v.addVertex(m, x1, y1, z0).setColor(r, g, b, a); v.addVertex(m, x0, y1, z0).setColor(r, g, b, a); // верх
        v.addVertex(m, x0, y0, z0).setColor(r, g, b, a); v.addVertex(m, x1, y0, z0).setColor(r, g, b, a);
        v.addVertex(m, x1, y0, z1).setColor(r, g, b, a); v.addVertex(m, x0, y0, z1).setColor(r, g, b, a); // низ
    }

    /** Общий буфер вершин (им же пользуется TargetFx). */
    static BufferBuilder buf() {
        if (buffer == null)
            buffer = new BufferBuilder(allocator, PIPE.getVertexFormatMode(), PIPE.getVertexFormat());
        return buffer;
    }

    static void draw(Minecraft client) {
        MeshData built = buffer.buildOrThrow();
        MeshData.DrawState dp = built.drawState();
        VertexFormat format = dp.format();

        int size = dp.vertexCount() * format.getVertexSize();
        if (vertexBuffer == null || vertexBuffer.size() < size) {
            if (vertexBuffer != null) vertexBuffer.close();
            vertexBuffer = new MappableRingBuffer(() -> "aimassist hitfx", GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_MAP_WRITE, size);
        }
        CommandEncoder enc = RenderSystem.getDevice().createCommandEncoder();
        try (GpuBuffer.MappedView mv = enc.mapBuffer(vertexBuffer.currentBuffer().slice(0, built.vertexBuffer().remaining()), false, true)) {
            MemoryUtil.memCopy(built.vertexBuffer(), mv.data());
        }
        GpuBuffer vertices = vertexBuffer.currentBuffer();

        built.sortQuads(allocator, RenderSystem.getProjectionType().vertexSorting());
        GpuBuffer indices = PIPE.getVertexFormat().uploadImmediateIndexBuffer(built.indexBuffer());
        VertexFormat.IndexType indexType = built.drawState().indexType();

        GpuBufferSlice transforms = RenderSystem.getDynamicUniforms()
            .writeTransform(RenderSystem.getModelViewMatrix(), COLOR_MODULATOR, MODEL_OFFSET, TEXTURE_MATRIX);
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "aimassist hitfx render", client.getMainRenderTarget().getColorTextureView(), OptionalInt.empty(),
                client.getMainRenderTarget().getDepthTextureView(), OptionalDouble.empty())) {
            pass.setPipeline(PIPE);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transforms);
            pass.setVertexBuffer(0, vertices);
            pass.setIndexBuffer(indices, indexType);
            pass.drawIndexed(0, 0, dp.indexCount(), 1);
        }
        built.close();
        vertexBuffer.rotate();
        buffer = null;
    }
}
