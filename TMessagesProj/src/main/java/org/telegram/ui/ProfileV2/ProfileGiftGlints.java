package org.telegram.ui.ProfileV2;

import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.os.Build;
import android.view.View;

import org.telegram.messenger.FileLog;
import org.telegram.ui.Components.ProfileActionsView;

import java.util.Arrays;

/**
 * The gifts' glints on the glass buttons (Telegram-iOS {@code ProfileGiftOrbitsView.layoutLights}'s glints,
 * {@code Glints.swift}): a drop within 130 pt of a button lights its edge on its side, in the drop's colour. Drawn over
 * each button's glass by the buttons' view; Android 13 and up (AGSL), none before.
 */
public final class ProfileGiftGlints implements ProfileActionsView.GlassOverlay {

    private static final float REACH = 130f;

    private final ProfileGiftOrbitsView orbits;
    private RuntimeShader shader;
    private Paint paint;
    private boolean failed;
    private final float[] lights = new float[ProfileGiftDropShaders.MAX_LIGHTS * 7];
    private final float[] uniforms = new float[ProfileGiftDropShaders.MAX_LIGHTS * 8];
    private final int[] orbitsLocation = new int[2];
    private final int[] viewLocation = new int[2];
    private final RectF box = new RectF();

    public ProfileGiftGlints(ProfileGiftOrbitsView orbits) {
        this.orbits = orbits;
    }

    @Override
    public void drawOver(View view, Canvas canvas, RectF rect, float radius, float alpha) {
        // A software canvas (a snapshot) cannot draw a RuntimeShader: no glints there, and none lost for the screen.
        if (Build.VERSION.SDK_INT < 33 || failed || alpha <= 0.01f || rect.isEmpty() || !canvas.isHardwareAccelerated()) {
            return;
        }
        final int saveCount = canvas.save();
        try {
            draw33(view, canvas, rect, radius, alpha);
        } catch (Throwable e) {
            FileLog.e(e);
            failed = true;
        } finally {
            canvas.restoreToCount(saveCount);
        }
    }

    private void draw33(View view, Canvas canvas, RectF rect, float radius, float alpha) {
        if (Build.VERSION.SDK_INT < 33) {
            return;
        }
        final float fade = orbits.getShownFade() * alpha;
        if (fade <= 0.01f) {
            return;
        }
        final int count = orbits.getGlintLights(lights);
        if (count == 0) {
            return;
        }
        final float u = orbits.getPixelsPerPoint();
        // The drops from the orbits' pixels to this view's.
        orbits.getLocationInWindow(orbitsLocation);
        view.getLocationInWindow(viewLocation);
        final float dx = orbitsLocation[0] - viewLocation[0];
        final float dy = orbitsLocation[1] - viewLocation[1];
        box.set(rect);
        box.inset(-3f * u, -3f * u);
        Arrays.fill(uniforms, 0f);
        int n = 0;
        for (int i = 0; i < count; i++) {
            final int o = i * 7;
            final float x = lights[o] + dx;
            final float y = lights[o + 1] + dy;
            final float r = lights[o + 2];
            if (r < 0.5f * u) {
                continue;
            }
            final float ox = Math.max(Math.max(rect.left - x, 0f), x - rect.right);
            final float oy = Math.max(Math.max(rect.top - y, 0f), y - rect.bottom);
            if ((float) Math.hypot(ox, oy) - r >= REACH * u) {
                continue;
            }
            final int k = n * 8;
            uniforms[k] = (x - box.left) / u;
            uniforms[k + 1] = (y - box.top) / u;
            uniforms[k + 2] = r / u;
            uniforms[k + 3] = lights[o + 6];
            uniforms[k + 4] = lights[o + 3];
            uniforms[k + 5] = lights[o + 4];
            uniforms[k + 6] = lights[o + 5];
            n++;
        }
        if (n == 0) {
            return;
        }
        if (shader == null) {
            shader = new RuntimeShader(ProfileGiftDropShaders.GLINT);
            paint = new Paint();
            paint.setShader(shader);
            paint.setBlendMode(BlendMode.PLUS);
        }
        shader.setFloatUniform("uShape", box.width() / 2f / u, box.height() / 2f / u, rect.width() / 2f / u, rect.height() / 2f / u);
        shader.setFloatUniform("uExtra", u, radius / u, 0f, 0f);
        shader.setFloatUniform("uDrops", uniforms);
        shader.setFloatUniform("uCount", n);
        paint.setAlpha((int) (255 * Math.min(1f, fade)));
        canvas.translate(box.left, box.top);
        canvas.drawRect(0, 0, box.width(), box.height(), paint);
    }
}
