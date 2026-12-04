package org.telegram.ui.ProfileV2;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;

import org.telegram.messenger.FileLog;

/**
 * The night club's light (Telegram-iOS {@code ProfileClubLightView} and {@code ProfileClubLight.metal}), drawn over the
 * header's backdrop and under the gifts and the photo: the backdrop dims by {@code club · (0.5 − 0.14 · bass)}, each drop
 * throws a pool of its colour 2.6 times its radius wide, and on the beat the drops' mixed colour flashes behind the
 * avatar. Premultiplied: the light adds, the alpha darkens what is under it. Without AGSL (before Android 13) the same
 * terms are drawn with radial gradients.
 */
public final class ProfileClubLight {

    static final int MAX_DROPS = 16;
    /** Seven numbers a drop: x, y (points, in the backdrop), radius (times alpha), r, g, b, glow. */
    public static final int STRIDE = 7;

    static final String SHADER =
        "uniform float4 uAvatar;\n" +   // x, y, radius (points), club
        "uniform float4 uMusic;\n" +    // beat, bass, pixels per point, 0
        "uniform float4 uFallback;\n" + // the flash's colour without gifts
        "uniform float4 uDrops[32];\n" + // (x, y, radius, glow), (r, g, b, 0)
        "uniform float uCount;\n" +
        "\n" +
        "half4 main(float2 position) {\n" +
        "    float2 screen = position / uMusic.z;\n" +
        "    float club = uAvatar.w;\n" +
        "    float beat = uMusic.x;\n" +
        "    float bass = uMusic.y;\n" +
        "    float dim = club * (0.5 - 0.14 * bass);\n" +
        "    float3 light = float3(0.0);\n" +
        "    float3 mixed = float3(0.0);\n" +
        "    float total = 0.0;\n" +
        "    for (int i = 0; i < 16; i++) {\n" +
        "        if (float(i) < uCount) {\n" +
        "            float4 a = uDrops[i * 2];\n" +
        "            float3 tint = uDrops[i * 2 + 1].rgb;\n" +
        "            float rr = a.z;\n" +
        "            if (rr >= 0.5) {\n" +
        "                mixed += tint;\n" +
        "                total += 1.0;\n" +
        "                float reach = rr * 2.6;\n" +
        "                float2 d = screen - a.xy;\n" +
        "                float far = dot(d, d);\n" +
        "                if (far <= 9.0 * reach * reach) {\n" +
        "                    light += tint * exp(-far / (reach * reach)) * (0.1 + 0.32 * a.w);\n" +
        "                }\n" +
        "            }\n" +
        "        }\n" +
        "    }\n" +
        "    mixed = total > 0.0 ? mixed / total : uFallback.rgb;\n" +
        "    float r = distance(screen, uAvatar.xy) / max(uAvatar.z, 1.0);\n" +
        "    if (beat > 0.001 && r < 8.0) {\n" +
        "        light += mixed * exp(-r * r * 0.2) * 0.22 * beat;\n" +
        "    }\n" +
        "    float3 color = light * club;\n" +
        "    return half4(half3(color), half(dim));\n" +
        "}\n";

    private final float pxPerPt;
    private Object shader;
    private boolean shaderFailed;
    private final Paint paint = new Paint();
    private final Paint fallbackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final android.graphics.PorterDuffXfermode ADD = new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.ADD);
    private final float[] dropUniforms = new float[MAX_DROPS * 8];

    private final float[] drops = new float[MAX_DROPS * STRIDE];
    private int count;
    private float avatarX, avatarY, avatarRadius, club, beat, bass;
    private int fallback = Color.WHITE;

    public ProfileClubLight(float pxPerPt) {
        this.pxPerPt = pxPerPt;
    }

    /**
     * This frame's light. {@code avatar*} and the drops in pixels on the backdrop; {@code lights} has
     * {@link #STRIDE} numbers a drop.
     */
    public void update(float avatarX, float avatarY, float avatarRadius, float club, float beat, float bass, int fallback, float[] lights, int lightCount) {
        this.avatarX = avatarX / pxPerPt;
        this.avatarY = avatarY / pxPerPt;
        this.avatarRadius = avatarRadius / pxPerPt;
        this.club = club;
        this.beat = beat;
        this.bass = bass;
        this.fallback = fallback;
        count = Math.min(lightCount, MAX_DROPS);
        for (int i = 0; i < count; i++) {
            final int o = i * STRIDE;
            drops[o] = lights[o] / pxPerPt;
            drops[o + 1] = lights[o + 1] / pxPerPt;
            drops[o + 2] = lights[o + 2] / pxPerPt;
            System.arraycopy(lights, o + 3, drops, o + 3, 4);
        }
    }

    /** Whether there is anything to draw: no club, no pass (a full-header pass for nothing would cost every frame). */
    public boolean isVisible() {
        return club > 0.001f;
    }

    public void draw(Canvas canvas, float width, float height) {
        if (!isVisible() || width <= 0 || height <= 0) {
            return;
        }
        // A software canvas (a snapshot) cannot draw a RuntimeShader: the gradients draw the same light there.
        if (Build.VERSION.SDK_INT >= 33 && !shaderFailed && canvas.isHardwareAccelerated()) {
            try {
                drawShader(canvas, width, height);
                return;
            } catch (Throwable e) {
                FileLog.e(e);
                shaderFailed = true;
            }
        }
        drawFallback(canvas, width, height);
    }

    private void drawShader(Canvas canvas, float width, float height) {
        if (Build.VERSION.SDK_INT < 33) {
            return;
        }
        RuntimeShader s = (RuntimeShader) shader;
        if (s == null) {
            s = new RuntimeShader(SHADER);
            shader = s;
        }
        s.setFloatUniform("uAvatar", avatarX, avatarY, avatarRadius, club);
        s.setFloatUniform("uMusic", beat, bass, pxPerPt, 0f);
        s.setFloatUniform("uFallback", Color.red(fallback) / 255f, Color.green(fallback) / 255f, Color.blue(fallback) / 255f, 1f);
        java.util.Arrays.fill(dropUniforms, 0f);
        for (int i = 0; i < count; i++) {
            final int o = i * STRIDE;
            final int u = i * 8;
            dropUniforms[u] = drops[o];
            dropUniforms[u + 1] = drops[o + 1];
            dropUniforms[u + 2] = drops[o + 2];
            dropUniforms[u + 3] = drops[o + 6];
            dropUniforms[u + 4] = drops[o + 3];
            dropUniforms[u + 5] = drops[o + 4];
            dropUniforms[u + 6] = drops[o + 5];
        }
        s.setFloatUniform("uDrops", dropUniforms);
        s.setFloatUniform("uCount", count);
        paint.setShader(s);
        canvas.drawRect(0, 0, width, height, paint);
    }

    /** The same terms without AGSL: the dim as a black wash, the pools and the flash as additive radial gradients. */
    private void drawFallback(Canvas canvas, float width, float height) {
        final float dim = club * (0.5f - 0.14f * bass);
        fallbackPaint.setShader(null);
        fallbackPaint.setXfermode(null);
        fallbackPaint.setColor(Color.argb(Math.round(255 * Math.max(0f, Math.min(1f, dim))), 0, 0, 0));
        canvas.drawRect(0, 0, width, height, fallbackPaint);
        fallbackPaint.setXfermode(ADD);
        float mr = 0f, mg = 0f, mb = 0f;
        int total = 0;
        for (int i = 0; i < count; i++) {
            final int o = i * STRIDE;
            final float rr = drops[o + 2];
            if (rr < 0.5f) {
                continue;
            }
            mr += drops[o + 3];
            mg += drops[o + 4];
            mb += drops[o + 5];
            total++;
            // exp(−d²/reach²) drawn to 3 reaches, as a gradient at its stops.
            final float reach = rr * 2.6f * pxPerPt;
            final float strength = club * (0.1f + 0.32f * drops[o + 6]);
            pool(canvas, drops[o] * pxPerPt, drops[o + 1] * pxPerPt, reach, drops[o + 3], drops[o + 4], drops[o + 5], strength, 1f);
        }
        if (beat > 0.001f) {
            if (total > 0) {
                mr /= total;
                mg /= total;
                mb /= total;
            } else {
                mr = Color.red(fallback) / 255f;
                mg = Color.green(fallback) / 255f;
                mb = Color.blue(fallback) / 255f;
            }
            // exp(−0.2·r²) of the avatar's radius: a reach of the radius / √0.2.
            final float reach = (float) (Math.max(avatarRadius, 1f) * pxPerPt / Math.sqrt(0.2));
            pool(canvas, avatarX * pxPerPt, avatarY * pxPerPt, reach, mr, mg, mb, club * 0.22f * beat, 1f);
        }
        fallbackPaint.setXfermode(null);
        fallbackPaint.setShader(null);
    }

    private static final float[] STOPS = { 0f, 0.17f, 0.33f, 0.5f, 0.67f, 0.83f, 1f };
    private final int[] colors = new int[STOPS.length];

    private void pool(Canvas canvas, float x, float y, float reach, float r, float g, float b, float strength, float scale) {
        final float extent = reach * 3f;
        for (int i = 0; i < STOPS.length; i++) {
            final float d = STOPS[i] * 3f;
            final float k = (float) Math.exp(-d * d) * strength * scale;
            colors[i] = Color.argb(255, clamp255(r * k), clamp255(g * k), clamp255(b * k));
        }
        colors[STOPS.length - 1] = Color.BLACK;
        fallbackPaint.setShader(new RadialGradient(x, y, extent, colors, STOPS, Shader.TileMode.CLAMP));
        canvas.drawCircle(x, y, extent, fallbackPaint);
    }

    private static int clamp255(float v) {
        return Math.max(0, Math.min(255, Math.round(v * 255f)));
    }
}
