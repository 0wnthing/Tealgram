package org.telegram.ui.ProfileV2;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.AnimationUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.customview.widget.ExploreByTouchHelper;
import androidx.annotation.RequiresApi;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.LocaleController;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_stars;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedEmojiDrawable;
import org.telegram.ui.ProfileActivity;
import org.telegram.ui.Stars.ProfileGiftsView;
import org.telegram.ui.Stars.StarsController;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/**
 * Profile v2's gifts: liquid glass drops orbiting the avatar on three tilted rings, some in front of it and some behind,
 * that can be grabbed, thrown and spun, drawn into the avatar as the header pulls up and scattered as the photo opens.
 * A port of Telegram-iOS's {@code ProfileGiftOrbitsView}: the same orbit ({@link ProfileOrbit}), placement
 * ({@link ProfileGiftPlacement}), snow globes ({@link ProfileGiftSparkles}) and drop shaders ({@link ProfileGiftDropShaders}).
 * <p>
 * Two views, as iOS's two containers: this one, under the avatar, draws the drops behind it; {@link #getFrontView()}
 * draws those in front and the avatar's rim light. Unlike iOS, where both are under the titles and the buttons, the
 * profile puts the front view over everything in its header (the name, the status, the buttons): the drops in front of
 * the avatar pass over them, and a touch on one of them takes it before the button under it. The orbit steps once a
 * frame in this view's draw (it draws first), on the frame's animation time.
 * <p>
 * On iOS the drops' motion during the profile's open and its flights is baked into render-server keyframes, so a busy
 * main thread cannot stall it. Android draws the drops from the view's display list each frame, so they step live from
 * the open's first frame; the bake has no counterpart here.
 */
@SuppressLint("ViewConstructor")
public class ProfileGiftOrbitsView extends ProfileGiftsView {

    /** One orbit point in pixels: the orbit is sized against iOS's 120 pt avatar, Android's rests at 96 dp. */
    private static final float UNIT_DP = 96f / 120f;

    private final float u = AndroidUtilities.density * UNIT_DP;

    private final ProfileOrbit orbit = new ProfileOrbit(new ArrayList<>());
    private final FrontView frontView;
    private final HashMap<String, Drop> drops = new HashMap<>();
    private final HashMap<String, Gift> giftsById = new HashMap<>();
    private ArrayList<ProfileOrbit.Moment> moments = new ArrayList<>();
    private final ProfileGiftPlacement.Inputs inputs = new ProfileGiftPlacement.Inputs();
    private final ProfileGiftPlacement.Placement placement = new ProfileGiftPlacement.Placement();
    private final double[] pull = new double[2];

    private double time;
    private double flowPhase;
    private long lastFrameMs = -1;
    private boolean clockRunning;
    private double shownFade = 1.0;
    private float lastExpand;
    private boolean expandIsRising = true;
    private float collapseRaw = 1f;
    /** The avatar's centre at rest, below the header's bottom edge (it rides the header as it pulls up). */
    private float restOffsetY = Float.NaN;
    private boolean hasLayout;
    private float avatarCX, avatarCY, avatarRadiusPx;

    /** This peer's music this frame: a later stage feeds it (the formation speeds up with the energy, pulses on the beat). */
    public ProfileOrbitPulseProvider pulseProvider;
    /** How much the profile is in the night club: the drops glow neon. A later stage feeds it. */
    public float night;

    public interface ProfileOrbitPulseProvider {
        ProfileOrbitPulse pulse();
    }

    /** What is behind the drops, for their lens: drawn in this view's coordinates. */
    public interface LensBackdrop {
        /** The header's backdrop (its colour, pattern and club light). */
        void drawBackdrop(Canvas canvas);

        /**
         * What the drops in front of the avatar are over, as the page shows it: the avatar, and the name, the status and
         * the buttons under it (the front view is drawn over them all).
         */
        void drawFront(Canvas canvas);
    }

    private LensBackdrop lensBackdrop;
    private boolean lensFailed;
    private Object lensBackNode, lensFrontNode;
    private long lensSourcesFrameMs = -1;
    private boolean lensFrontRecorded;

    /** The drops refract what is behind them (Android 13+): without it, they are drawn over it as they are. */
    public void setLensBackdrop(LensBackdrop backdrop) {
        lensBackdrop = backdrop;
        invalidate();
    }

    private boolean lensEnabled(Canvas canvas) {
        return Build.VERSION.SDK_INT >= 33 && lensBackdrop != null && !lensFailed && canvas.isHardwareAccelerated();
    }

    /**
     * The capture the drops sample: the backdrop, and for the drops in front of the avatar the avatar, the titles and the
     * buttons over it; once a frame.
     */
    @RequiresApi(33)
    private RenderNode lensSource(boolean front) {
        if (lensBackNode == null) {
            lensBackNode = new RenderNode("profileGiftLensBack");
            lensFrontNode = new RenderNode("profileGiftLensFront");
        }
        final RenderNode back = (RenderNode) lensBackNode;
        final RenderNode frontNode = (RenderNode) lensFrontNode;
        if (lensSourcesFrameMs != lastFrameMs) {
            lensSourcesFrameMs = lastFrameMs;
            lensFrontRecorded = false;
            back.setPosition(0, 0, getWidth(), getHeight());
            final RecordingCanvas c = back.beginRecording();
            try {
                lensBackdrop.drawBackdrop(c);
            } finally {
                back.endRecording();
            }
        }
        if (!front) {
            return back;
        }
        if (!lensFrontRecorded) {
            lensFrontRecorded = true;
            frontNode.setPosition(0, 0, getWidth(), getHeight());
            final RecordingCanvas c = frontNode.beginRecording();
            try {
                c.drawRenderNode(back);
                lensBackdrop.drawFront(c);
            } finally {
                frontNode.endRecording();
            }
        }
        return frontNode;
    }

    private final ArrayList<Drop> backOrder = new ArrayList<>();
    private final ArrayList<Drop> frontOrder = new ArrayList<>();
    private final float[] lightData = new float[ProfileGiftDropShaders.MAX_LIGHTS * 8];
    private int lightCount;
    /** Each shown drop's light for the night club, in this view's pixels: {@link ProfileClubLight#STRIDE} numbers a drop. */
    private final float[] clubLights = new float[ProfileClubLight.MAX_DROPS * ProfileClubLight.STRIDE];
    private int clubLightCount;
    /** Each shown drop's light on the glass buttons, in this view's pixels: x, y, radius, r, g, b, strength. */
    private final float[] glintLights = new float[ProfileGiftDropShaders.MAX_LIGHTS * 7];
    private int glintLightCount;
    private final ArrayList<View> glintViews = new ArrayList<>();

    public ProfileGiftOrbitsView(Context context, int currentAccount, long dialogId, @NonNull View avatarContainer, ProfileActivity.AvatarImageView avatarImage, Theme.ResourcesProvider resourcesProvider) {
        super(context, currentAccount, dialogId, avatarContainer, avatarImage, resourcesProvider);
        // the drops are this view's own: not the base view's bubbles (nor their shaders, nor their spin)
        setBubbles(false);
        frontView = new FrontView(context);
        updateReduceMotion();
    }

    @Override
    public View getFrontView() {
        return frontView;
    }

    private void updateReduceMotion() {
        final boolean reduce = Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled();
        orbit.reduceMotion = reduce;
        inputs.reduceMotion = reduce;
        if (orbit.getCruise() != (reduce ? 0.0 : ProfileOrbit.CRUISE)) {
            orbit.setCruise(reduce ? 0.0 : ProfileOrbit.CRUISE);
        }
    }

    /**
     * The drops' lights for the night club, in this view's pixels; their count. Hidden or gone drops have none.
     */
    public int getClubLights(float[] out) {
        if (inputs.gates.isGone || getVisibility() != VISIBLE || getAlpha() <= 0f) {
            return 0;
        }
        final int n = Math.min(clubLightCount, out.length / ProfileClubLight.STRIDE);
        System.arraycopy(clubLights, 0, out, 0, n * ProfileClubLight.STRIDE);
        return n;
    }

    /** A view with glass buttons that draws the drops' glints ({@link ProfileGiftGlints}): redrawn as the drops move. */
    public void addGlintView(View view) {
        if (!glintViews.contains(view)) {
            glintViews.add(view);
        }
    }

    /**
     * The drops' light on the glass buttons, in this view's pixels: seven numbers a drop (x, y, radius, r, g, b,
     * strength); their count. None while the drops are hidden or gone.
     */
    public int getGlintLights(float[] out) {
        if (inputs.gates.isGone || getVisibility() != VISIBLE || getAlpha() <= 0f || shownFade <= 0.01) {
            return 0;
        }
        final int n = Math.min(glintLightCount, out.length / 7);
        System.arraycopy(glintLights, 0, out, 0, n * 7);
        return n;
    }

    /** The drops' fade for edit mode, search and selection: the glints fade with it. */
    public float getShownFade() {
        return (float) shownFade;
    }

    /** One orbit point in pixels. */
    public float getPixelsPerPoint() {
        return u;
    }

    /** The page's scroll as the drops' suction into the avatar, 0…1. */
    public float getSuction() {
        return 1f - Math.max(0f, Math.min(1f, collapseRaw));
    }

    /** The photo's expansion, 0…1. */
    public float getExpand() {
        return expandProgress;
    }

    /** The drops are hidden by the page (the action bar's selection, another mode): so is the club. */
    public boolean isHiddenByPage() {
        return !active || actionBarProgress > 0.5f;
    }

    /** The music started or is settling: the orbits take frames for it. */
    public void wakeForMusic() {
        invalidate();
    }

    private ProfileOrbitPulse pulse() {
        final ProfileOrbitPulse pulse = pulseProvider != null ? pulseProvider.pulse() : null;
        return pulse != null ? pulse : ProfileOrbitPulse.SILENCE;
    }

    // The gifts

    @Override
    public void update() {
        super.update();
        giftsById.clear();
        final ArrayList<String> ids = new ArrayList<>(gifts.size());
        for (Gift gift : gifts) {
            final String id = String.valueOf(gift.id);
            ids.add(id);
            giftsById.put(id, gift);
        }
        // New gifts spring in from nothing, removed ones shrink out with what they had.
        orbit.setIds(ids);
        wake();
    }

    // The page's inputs: the same calls today's gifts view takes.

    @Override
    public void setCollapseProgress(float progress, boolean isOpening) {
        super.setCollapseProgress(progress, isOpening);
        if (collapseRaw != progress) {
            collapseRaw = progress;
            wake();
        }
    }

    @Override
    public void setExpandProgress(float progress) {
        super.setExpandProgress(progress);
        wake();
    }

    @Override
    public void setExpandCoords(float y) {
        super.setExpandCoords(y);
        wake();
    }

    @Override
    public void setActionBarActionMode(float progress) {
        super.setActionBarActionMode(progress);
        wake();
    }

    @Override
    public void setActive(boolean f) {
        super.setActive(f);
        if (!f) {
            cancelOrbitTouch();
        }
        wake();
    }

    @Override
    public void setAlpha(float alpha) {
        super.setAlpha(alpha);
        if (frontView != null) {
            frontView.setAlpha(alpha);
        }
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        if (frontView != null) {
            frontView.setVisibility(visibility);
        }
    }

    @Override
    public void invalidate() {
        super.invalidate();
        if (frontView != null) {
            frontView.invalidate();
        }
    }

    private void wake() {
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        lastFrameMs = -1;
        updateReduceMotion();
        for (Drop drop : drops.values()) {
            drop.attach();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (spinState == SPIN_HANDED_OFF && handOffTarget != null) {
            // The page's scroll had the drag: it ends it.
            final long now = android.os.SystemClock.uptimeMillis();
            final MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0, 0, 0);
            handOffTarget.dispatchTouchEvent(cancel);
            cancel.recycle();
        }
        cancelTouch();
        for (Drop drop : drops.values()) {
            drop.detach();
        }
        // The lens's captures hold the header's last frame: let it go.
        if (Build.VERSION.SDK_INT >= 33) {
            discardLensNodes();
        }
    }

    @RequiresApi(33)
    private void discardLensNodes() {
        if (lensBackNode != null) {
            ((RenderNode) lensBackNode).discardDisplayList();
            ((RenderNode) lensFrontNode).discardDisplayList();
        }
        lensSourcesFrameMs = -1;
        for (Drop drop : drops.values()) {
            if (drop.lensNode != null) {
                ((RenderNode) drop.lensNode).discardDisplayList();
            }
        }
    }

    // The frame

    /** The page's inputs this frame, in the orbit's points. */
    private void readInputs() {
        final float realX = avatarContainer.getX();
        final float realY = avatarContainer.getY();
        final float realW = avatarContainer.getWidth() * avatarContainer.getScaleX();
        final float realH = avatarContainer.getHeight() * avatarContainer.getScaleY();
        avatarCX = realX + realW / 2f;
        avatarCY = realY + realH / 2f;
        avatarRadiusPx = Math.min(realW, realH) / 2f;

        final double suction = 1.0 - Math.max(0f, Math.min(1f, collapseRaw));
        final float expand = expandProgress;
        if (expand != lastExpand) {
            expandIsRising = expand > lastExpand;
            lastExpand = expand;
        }
        // The orbits' centre is the avatar at rest; it rides the header's bottom edge as the header pulls up.
        if (suction < 0.001 && expand < 0.001 && expandY > 0) {
            restOffsetY = avatarCY - expandY;
        }
        final float restCX = getWidth() / 2f;
        final float restCY = Float.isNaN(restOffsetY) ? avatarCY : expandY + restOffsetY;

        final boolean hidden = !active || actionBarProgress > 0.5f;
        ProfileGiftPlacement.gates(hidden, expand, expandIsRising, suction, inputs.gates);
        inputs.centerX = restCX / u;
        inputs.centerY = restCY / u;
        inputs.suckCenterX = avatarCX / u;
        inputs.suckCenterY = avatarCY / u;
        inputs.stretch = 0.0;
        inputs.expand = expand;
        inputs.expandIsRising = expandIsRising;

        orbit.centerX = inputs.centerX;
        orbit.centerY = inputs.centerY;
        orbit.avatarRadius = Math.max(avatarRadiusPx, AndroidUtilities.dp(48)) / u;
        orbit.boundsLeft = 0;
        orbit.boundsTop = 0;
        orbit.boundsRight = getWidth() / u;
        orbit.boundsBottom = Math.max(expandY, getHeight() * 0.3f) / u;
        if (!inputs.gates.isInteractive) {
            // The drops stop taking the finger; a drag already handed to the page's scroll goes on to its end.
            cancelOrbitTouch();
        }
        hasLayout = getWidth() > 0;
    }

    private boolean flightsMoving() {
        for (Drop drop : drops.values()) {
            if (drop.flight != null && drop.flight.isMoving()) {
                return true;
            }
        }
        return false;
    }

    /** Whether the clock should keep stepping the orbits. */
    private boolean needsFrames() {
        if (gifts.isEmpty() && orbit.getSatellites().isEmpty()) {
            return false;
        }
        if (!isAttachedToWindow() || getVisibility() != VISIBLE || inputs.gates.isGone) {
            return false;
        }
        if (Math.abs(shownFade - inputs.gates.shown) > 0.001) {
            return true;
        }
        if (inputs.gates.shown <= 0.0) {
            return false;
        }
        return orbit.isMoving() || flightsMoving() || pulse().on > 0.001;
    }

    /** One step of the orbits on this frame's time (once a frame, whichever view draws first). */
    private void frame() {
        final long now = AnimationUtils.currentAnimationTimeMillis();
        if (now == lastFrameMs) {
            return;
        }
        readInputs();
        final boolean wasRunning = clockRunning;
        final double dt = (wasRunning && lastFrameMs >= 0) ? Math.min(Math.max((now - lastFrameMs) / 1000.0, 0.0), 0.1) : 0.0;
        lastFrameMs = now;
        final ProfileOrbitPulse pulse = pulse();
        if (dt > 0.0) {
            time += dt;
            // Edit mode, search and selection fade the drops over 0.2 s.
            final double fadeStep = dt / 0.2;
            if (shownFade < inputs.gates.shown) {
                shownFade = Math.min(inputs.gates.shown, shownFade + fadeStep);
            } else if (shownFade > inputs.gates.shown) {
                shownFade = Math.max(inputs.gates.shown, shownFade - fadeStep);
            }
            flowPhase += dt * 0.9;
        } else if (!wasRunning && !needsFrames()) {
            shownFade = inputs.gates.shown;
        }
        inputs.shownFade = shownFade;
        // The scene moved without the clock (a scroll, the pull): the drops follow without a physics step.
        moments = orbit.step(dt, time, pulse);
        layoutDrops(dt);
        clockRunning = needsFrames();
    }

    private final HashSet<String> validIds = new HashSet<>();

    private void layoutDrops(double dt) {
        backOrder.clear();
        frontOrder.clear();
        lightCount = 0;
        clubLightCount = 0;
        final int glintsBefore = glintLightCount;
        glintLightCount = 0;
        final HashSet<String> valid = validIds;
        valid.clear();
        for (int i = 0; i < moments.size(); i++) {
            final ProfileOrbit.Moment m = moments.get(i);
            valid.add(m.id);
            Drop drop = drops.get(m.id);
            if (drop == null) {
                final Gift gift = giftsById.get(m.id);
                if (gift == null) {
                    continue;
                }
                drop = new Drop(gift);
                drops.put(m.id, drop);
                if (isAttachedToWindow()) {
                    drop.attach();
                }
            }
            // Where the drop is drawn: the pull's spread, the photo's scatter, the scroll's suck-in spiral and the melt.
            drop.flight = ProfileGiftPlacement.place(m, drop.flight, inputs, dt, clockRunning, placement);
            final double radius = placement.radius;
            final double alpha = placement.alpha;
            final double grow = Math.min(Math.max(m.grow, 0.0), 1.0);
            drop.globe.step(dt, placement.x, placement.y, radius, grow, 0.0);
            // A melted or drawn-in drop is not drawn.
            drop.visible = !(alpha < 0.01 || radius < 0.5);
            if (!drop.visible) {
                drop.setPlaying(false, time);
                continue;
            }
            drop.x = placement.x;
            drop.y = placement.y;
            drop.radius = radius;
            drop.alpha = alpha;
            drop.grow = grow;
            drop.wobble = 1.05 * (1.0 - 0.45 * grow) * m.liquid;
            drop.dim = 0.08 * Math.min(Math.max(-m.z / 100.0, 0.0), 1.0);
            drop.fill = 1.0 + Math.min(Math.max(m.grow, 0.0), 1.2);
            drop.glow = ProfileGiftPlacement.clubNeonGlow(Math.min(m.glow, 1.4), night);
            ProfileGiftPlacement.surfacePull(m.pullX, m.pullY, radius, radius, pull);
            drop.pullX = pull[0];
            drop.pullY = pull[1];
            drop.squashX = m.squashX;
            drop.squashY = m.squashY;
            drop.starCount = drop.globe.packed(radius, time, grow, m.beat, drop.stars);
            drop.setPlaying(m.isPlaying, time);
            // Behind the avatar: under it; in front: over it. The moments come sorted by depth.
            if (placement.isFront) {
                frontOrder.add(drop);
            } else {
                backOrder.add(drop);
            }
            if (clubLightCount < ProfileClubLight.MAX_DROPS && alpha > 0.01) {
                final int o = clubLightCount * ProfileClubLight.STRIDE;
                clubLights[o] = (float) (drop.x * u);
                clubLights[o + 1] = (float) (drop.y * u);
                clubLights[o + 2] = (float) (radius * alpha * u);
                clubLights[o + 3] = drop.r;
                clubLights[o + 4] = drop.g;
                clubLights[o + 5] = drop.b;
                clubLights[o + 6] = (float) m.glow;
                clubLightCount++;
            }
            if (glintLightCount < ProfileGiftDropShaders.MAX_LIGHTS && alpha > 0.01) {
                final int o = glintLightCount * 7;
                glintLights[o] = (float) (drop.x * u);
                glintLights[o + 1] = (float) (drop.y * u);
                glintLights[o + 2] = (float) (radius * u);
                glintLights[o + 3] = drop.r;
                glintLights[o + 4] = drop.g;
                glintLights[o + 5] = drop.b;
                glintLights[o + 6] = (float) (alpha * (m.z > 0.0 ? 1.0 : 0.55) * (0.5 + 0.6 * m.glow));
                glintLightCount++;
            }
            if (lightCount < ProfileGiftDropShaders.MAX_LIGHTS) {
                final int o = lightCount * 8;
                lightData[o] = (float) (drop.x - avatarCX / u);
                lightData[o + 1] = (float) (drop.y - avatarCY / u);
                lightData[o + 2] = (float) radius;
                lightData[o + 3] = (float) ((m.z > 0.0 ? 1.0 : 0.55) * alpha);
                lightData[o + 4] = drop.r;
                lightData[o + 5] = drop.g;
                lightData[o + 6] = drop.b;
                lightData[o + 7] = 0f;
                lightCount++;
            }
        }
        // The glass buttons follow the drops' light while it moves, and once more as it goes.
        if (glintLightCount > 0 || glintsBefore > 0) {
            for (int i = 0; i < glintViews.size(); i++) {
                glintViews.get(i).invalidate();
            }
        }
        if (drops.size() > valid.size()) {
            final ArrayList<String> gone = new ArrayList<>();
            for (String id : drops.keySet()) {
                if (!valid.contains(id)) {
                    gone.add(id);
                }
            }
            for (String id : gone) {
                final Drop drop = drops.remove(id);
                if (drop != null) {
                    drop.detach();
                }
            }
        }
    }

    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {
        frame();
        if (!hasLayout || drops.isEmpty()) {
            scheduleNextFrame();
            return;
        }
        canvas.save();
        canvas.clipRect(0, 0, getWidth(), expandY);
        for (int i = 0; i < backOrder.size(); i++) {
            backOrder.get(i).draw(canvas, false);
        }
        canvas.restore();
        scheduleNextFrame();
    }

    private void scheduleNextFrame() {
        if (clockRunning) {
            super.invalidate();
            frontView.invalidate();
        }
    }

    /**
     * TalkBack's gift buttons (iOS {@code ProfileGiftOrbitsView.accessibilityElements}): each shown drop is a button named
     * by its gift and number, top to bottom and left to right, that opens the gift. None while the drops take no touches.
     */
    private final class GiftsAccessibility extends ExploreByTouchHelper {

        private final ArrayList<Drop> shown = new ArrayList<>();

        GiftsAccessibility(View host) {
            super(host);
        }

        private void collect() {
            shown.clear();
            if (!inputs.gates.isInteractive) {
                return;
            }
            for (int i = 0; i < gifts.size(); i++) {
                final Drop drop = drops.get(String.valueOf(gifts.get(i).id));
                if (drop != null && drop.visible && drop.alpha > 0.01) {
                    shown.add(drop);
                }
            }
            Collections.sort(shown, (a, b) -> {
                final double ay = (a.y - a.radius) * u;
                final double by = (b.y - b.radius) * u;
                if (Math.abs(ay - by) > 1.0) {
                    return Double.compare(ay, by);
                }
                return Double.compare(a.x - a.radius, b.x - b.radius);
            });
        }

        private int idOf(Drop drop) {
            // By id: update() makes new Gift objects for the same gifts, the drop keeps the one it was made with.
            for (int i = 0; i < gifts.size(); i++) {
                if (gifts.get(i).id == drop.gift.id) {
                    return i;
                }
            }
            return INVALID_ID;
        }

        @Override
        protected int getVirtualViewAt(float x, float y) {
            collect();
            for (int i = shown.size() - 1; i >= 0; i--) {
                final Drop drop = shown.get(i);
                if (Math.hypot(x - drop.x * u, y - drop.y * u) <= drop.radius * u) {
                    return idOf(drop);
                }
            }
            return INVALID_ID;
        }

        @Override
        protected void getVisibleVirtualViews(List<Integer> virtualViewIds) {
            collect();
            for (int i = 0; i < shown.size(); i++) {
                final int id = idOf(shown.get(i));
                if (id != INVALID_ID) {
                    virtualViewIds.add(id);
                }
            }
        }

        @Override
        protected void onPopulateNodeForVirtualView(int virtualViewId, @NonNull AccessibilityNodeInfoCompat node) {
            final Drop drop = virtualViewId >= 0 && virtualViewId < gifts.size() ? drops.get(String.valueOf(gifts.get(virtualViewId).id)) : null;
            if (drop == null) {
                node.setContentDescription("");
                node.setBoundsInParent(new Rect(0, 0, 1, 1));
                return;
            }
            node.setContentDescription(label(drop.gift));
            node.setClassName("android.widget.Button");
            node.setClickable(true);
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK);
            final int left = (int) Math.floor((drop.x - drop.radius) * u);
            final int top = (int) Math.floor((drop.y - drop.radius) * u);
            final int right = (int) Math.ceil((drop.x + drop.radius) * u);
            final int bottom = (int) Math.ceil((drop.y + drop.radius) * u);
            node.setBoundsInParent(new Rect(left, top, Math.max(right, left + 1), Math.max(bottom, top + 1)));
        }

        @Override
        protected boolean onPerformActionForVirtualView(int virtualViewId, int action, @Nullable Bundle arguments) {
            if (action == AccessibilityNodeInfoCompat.ACTION_CLICK && virtualViewId >= 0 && virtualViewId < gifts.size()) {
                onGiftClick(gifts.get(virtualViewId));
                return true;
            }
            return false;
        }
    }

    /** A gift's name for TalkBack: its title and number, as its sheet shows them. */
    private static String label(Gift gift) {
        if (gift.unique != null) {
            return gift.unique.title + " #" + LocaleController.formatNumber(gift.unique.num, ',');
        }
        // A gift made from an emoji status has its slug ("Name-123").
        final String slug = gift.slug != null ? gift.slug : "";
        final int dash = slug.lastIndexOf('-');
        return dash > 0 ? slug.substring(0, dash) + " #" + slug.substring(dash + 1) : slug;
    }

    /** The drops in front of the avatar and the avatar's rim light, over the header's titles and buttons. */
    private final class FrontView extends View {

        private Paint rimPaint;
        private RuntimeShader rimShader;
        private boolean rimFailed;
        private final float[] rimUniforms = new float[ProfileGiftDropShaders.MAX_LIGHTS * 8];

        private final GiftsAccessibility accessibility;

        FrontView(Context context) {
            super(context);
            accessibility = new GiftsAccessibility(this);
            ViewCompat.setAccessibilityDelegate(this, accessibility);
        }

        @Override
        protected boolean dispatchHoverEvent(MotionEvent event) {
            // Only over a gift: this view covers the whole header over the name, the status and the buttons, so a hover
            // elsewhere goes on to them, without this view announcing itself (it has no content of its own).
            return accessibility.dispatchHoverEvent(event);
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            frame();
            if (!hasLayout || drops.isEmpty()) {
                return;
            }
            canvas.save();
            canvas.clipRect(0, 0, getWidth(), expandY);
            drawRim(canvas);
            for (int i = 0; i < frontOrder.size(); i++) {
                frontOrder.get(i).draw(canvas, true);
            }
            canvas.restore();
            if (clockRunning) {
                invalidate();
            }
        }

        /** The drops' light on the round avatar's rim (only while the photo is a circle; it fades as it opens and as the drops are drawn in). */
        private void drawRim(Canvas canvas) {
            // A software canvas (a snapshot) cannot draw a RuntimeShader: no rim light there, and none lost for the screen.
            if (Build.VERSION.SDK_INT < 33 || rimFailed || lightCount == 0 || !canvas.isHardwareAccelerated()) {
                return;
            }
            final double rimAlpha = (1.0 - ProfileCurve.smooth(ProfileCurve.ramp(inputs.expand, 0.0, 0.1))) * (1.0 - inputs.gates.suck) * shownFade;
            if (rimAlpha <= 0.01 || avatarRadiusPx <= 0) {
                return;
            }
            drawRimShader(canvas, (float) rimAlpha);
        }

        @RequiresApi(33)
        private void drawRimShader(Canvas canvas, float rimAlpha) {
            final int count = canvas.save();
            try {
                if (rimShader == null) {
                    rimShader = new RuntimeShader(ProfileGiftDropShaders.LIGHT);
                    rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                    rimPaint.setShader(rimShader);
                    rimPaint.setBlendMode(BlendMode.PLUS);
                }
                // Two float4 a drop: x, y, radius, strength; r, g, b, 0. The rest stays zero.
                java.util.Arrays.fill(rimUniforms, 0f);
                System.arraycopy(lightData, 0, rimUniforms, 0, lightCount * 8);
                final float radius = avatarRadiusPx / u;
                rimShader.setFloatUniform("uRadius", radius);
                rimShader.setFloatUniform("uDrops", rimUniforms);
                rimShader.setFloatUniform("uCount", lightCount);
                rimPaint.setAlpha((int) (255 * rimAlpha));
                canvas.translate(avatarCX, avatarCY);
                canvas.scale(u, u);
                final float side = radius * 1.04f + 8f;
                canvas.drawRect(-side, -side, side, side, rimPaint);
            } catch (Throwable e) {
                FileLog.e(e);
                rimFailed = true;
            } finally {
                canvas.restoreToCount(count);
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            return onFrontTouch(event);
        }
    }

    // The drops

    private final class Drop {
        final Gift gift;
        final String id;
        final float r, g, b;
        final ProfileGiftSparkles globe = new ProfileGiftSparkles();
        final float[] stars = new float[ProfileGiftDropShaders.MAX_STARS * ProfileGiftSparkles.STRIDE];
        final ProfileGiftSymbolAtlas atlas;
        ProfileGiftPlacement.Flight flight;
        boolean visible;
        double x, y, radius, alpha, grow, wobble, dim, fill, glow, pullX, pullY, squashX, squashY;
        int starCount;
        private boolean playing;
        private double releasedAt = Double.NaN;
        private ImageReceiver stoppedReceiver;
        private Object stoppedAnimation;
        private boolean attached;

        private RuntimeShader bodyShader, frontShader;
        private Paint bodyPaint, frontPaint;
        private boolean shaderFailed;
        private boolean atlasFailed;
        private Bitmap shaderAtlas;
        private final float[] starUniforms = new float[ProfileGiftDropShaders.MAX_STARS * ProfileGiftSparkles.STRIDE];

        private Paint fallbackPaint, fallbackRim, fallbackSpec;
        private RadialGradient fallbackGradient;

        Drop(Gift gift) {
            this.gift = gift;
            this.id = String.valueOf(gift.id);
            r = Color.red(gift.color) / 255f;
            g = Color.green(gift.color) / 255f;
            b = Color.blue(gift.color) / 255f;
            TLRPC.Document pattern = null;
            if (gift.unique != null) {
                final TL_stars.starGiftAttributePattern attribute = StarsController.findAttribute(gift.unique.attributes, TL_stars.starGiftAttributePattern.class);
                if (attribute != null) {
                    pattern = attribute.document;
                }
            }
            atlas = pattern != null ? new ProfileGiftSymbolAtlas(currentAccount, pattern) : null;
        }

        void attach() {
            attached = true;
            if (atlas != null) {
                atlas.attach(ProfileGiftOrbitsView.this);
            }
            setPlaying(playing, time);
        }

        void detach() {
            attached = false;
            if (atlas != null) {
                atlas.detach();
            }
        }

        /** Held, the sticker plays; let go, it finishes its loop and stops after about 4 s. */
        void setPlaying(boolean isPlaying, double now) {
            final AnimatedEmojiDrawable sticker = gift.emojiDrawable;
            final ImageReceiver receiver = sticker != null ? sticker.getImageReceiver() : null;
            if (isPlaying) {
                releasedAt = Double.NaN;
                if (receiver != null) {
                    receiver.setAllowStartAnimation(true);
                    receiver.startAnimation();
                }
            } else if (playing) {
                releasedAt = now;
            } else if (receiver != null && (receiver != stoppedReceiver || receiver.getLottieAnimation() != stoppedAnimation) && (Double.isNaN(releasedAt) || now - releasedAt > 4.0)) {
                // Still at rest: the sticker's first frame (stopped once for each animation it loads).
                releasedAt = Double.NaN;
                receiver.setAllowStartAnimation(false);
                receiver.stopAnimation();
                stoppedReceiver = receiver;
                stoppedAnimation = receiver.getLottieAnimation();
            }
            if (isPlaying) {
                stoppedReceiver = null;
                stoppedAnimation = null;
            }
            playing = isPlaying;
        }

        void draw(Canvas canvas, boolean front) {
            if (!visible || alpha <= 0.01) {
                return;
            }
            final float px = (float) (x * u);
            final float py = (float) (y * u);
            if (!shaderFailed && lensEnabled(canvas)) {
                final int count = canvas.save();
                try {
                    drawLens(canvas, front);
                } catch (Throwable e) {
                    FileLog.e(e);
                    lensFailed = true;
                } finally {
                    canvas.restoreToCount(count);
                }
            }
            final int count = canvas.save();
            canvas.translate(px, py);
            if (Build.VERSION.SDK_INT < 33) {
                // Before Android 13 (no AGSL): the simple glass ball. Never on 13 and up.
                drawFallbackBody(canvas);
                drawSticker(canvas);
                drawFallbackFront(canvas);
            } else {
                // Android 13 and up: the liquid glass. The framework refuses a RuntimeShader on a software canvas (a
                // snapshot such as the blur behind a sheet): there the drop is its sticker alone for that one drawing,
                // and the glass stays for the screen. A shader that fails to build shows the sticker too, not the ball.
                final boolean shaded = canvas.isHardwareAccelerated() && !shaderFailed && drawShader(canvas, true);
                drawSticker(canvas);
                if (shaded) {
                    drawShader(canvas, false);
                }
            }
            canvas.restoreToCount(count);
        }

        private Object lensNode;
        private RuntimeShader lensShader;

        /**
         * The drop's lens (iOS {@code ProfileGiftLensLayers}): the capture of what is behind it, its side the amount
         * beyond the drop in 32 pt steps, sampled through the drop by the lens shader as the node's render effect. Under
         * the body, faded with the drop.
         */
        @RequiresApi(33)
        private void drawLens(Canvas canvas, boolean front) {
            final RenderNode source = lensSource(front);
            final double r = Math.max(radius, 0.5);
            final float side = (float) (ProfileGiftDropShaders.lensSide(r) * u);
            final int left = Math.round((float) (x * u) - side / 2f);
            final int top = Math.round((float) (y * u) - side / 2f);
            final int size = (int) Math.ceil(side);
            if (lensNode == null) {
                lensNode = new RenderNode("profileGiftLens");
                lensShader = new RuntimeShader(ProfileGiftDropShaders.LENS);
            }
            final RenderNode node = (RenderNode) lensNode;
            node.setPosition(left, top, left + size, top + size);
            final RecordingCanvas c = node.beginRecording(size, size);
            try {
                c.translate(-left, -top);
                c.drawRenderNode(source);
            } finally {
                node.endRecording();
            }
            lensShader.setFloatUniform("uGeometry", (float) r, u, 1f / u, 0f);
            lensShader.setFloatUniform("uMotion", (float) (time % 3600.0), (float) (flowPhase % 3600.0), (float) wobble, 0f);
            lensShader.setFloatUniform("uPullSquash", (float) pullX, (float) pullY, (float) squashX, (float) squashY);
            lensShader.setFloatUniform("uLens", (float) ProfileGiftDropShaders.LENS_MAGNIFICATION, (float) ProfileGiftDropShaders.LENS_RIM_PULL,
                (float) (x * u) - left, (float) (y * u) - top);
            node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(lensShader, "uBackdrop"));
            node.setAlpha((float) Math.min(1.0, alpha));
            canvas.drawRenderNode(node);
        }

        /** The gift's sticker floats in the liquid as its middle does (0.45 of the pull): about its width, a fifth larger held, swaying ±5°. */
        private void drawSticker(Canvas canvas) {
            final AnimatedEmojiDrawable sticker = gift.emojiDrawable;
            if (sticker == null) {
                return;
            }
            final double t = time;
            final double shown = radius * 0.95 * (1.0 + 0.2 * grow);
            final double angle = 5.0 * Math.sin(t * 0.5);
            final double sx = radius * 0.07 * Math.sin(t * 0.43);
            final double sy = radius * (0.06 * Math.sin(t * 0.61 + 1.0) + 0.03 * Math.sin(t * 1.1));
            final float half = (float) (shown * u / 2.0);
            canvas.save();
            canvas.translate((float) ((pullX * 0.45 + sx) * u), (float) ((pullY * 0.45 + sy) * u));
            canvas.rotate((float) angle);
            sticker.setBounds((int) -half, (int) -half, (int) half, (int) half);
            sticker.setAlpha((int) (255 * Math.min(1.0, alpha)));
            sticker.draw(canvas);
            canvas.restore();
        }

        private float drawSide() {
            // The pull's rubber band, the beat's ripple and the halo (22.5 pt at most).
            return (float) (radius * 1.69 + 24.0);
        }

        private boolean drawShader(Canvas canvas, boolean body) {
            if (Build.VERSION.SDK_INT < 33 || !canvas.isHardwareAccelerated()) {
                return false;
            }
            final int count = canvas.save();
            try {
                return drawShader33(canvas, body);
            } catch (Throwable e) {
                FileLog.e(e);
                shaderFailed = true;
                return false;
            } finally {
                canvas.restoreToCount(count);
            }
        }

        /** The gift's symbol for the stars, once loaded; a symbol that fails to load leaves the stars as halos only. */
        private Bitmap atlasBitmap() {
            if (atlas == null || atlasFailed) {
                return null;
            }
            try {
                return atlas.get();
            } catch (Throwable e) {
                FileLog.e(e);
                atlasFailed = true;
                return null;
            }
        }

        @RequiresApi(33)
        private boolean drawShader33(Canvas canvas, boolean body) {
            if (bodyShader == null) {
                bodyShader = new RuntimeShader(ProfileGiftDropShaders.BODY);
                frontShader = new RuntimeShader(ProfileGiftDropShaders.FRONT);
                bodyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                frontPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                bodyPaint.setShader(bodyShader);
                frontPaint.setShader(frontShader);
                setIcon(null);
            }
            final Bitmap icon = atlasBitmap();
            if (icon != null && icon != shaderAtlas) {
                setIcon(icon);
            }
            final RuntimeShader shader = body ? bodyShader : frontShader;
            final Paint paint = body ? bodyPaint : frontPaint;
            shader.setFloatUniform("uGeometry", (float) Math.max(radius, 0.5), u, 1f / u, 0f);
            shader.setFloatUniform("uMotion", (float) (time % 3600.0), (float) (flowPhase % 3600.0), (float) wobble, (float) dim);
            shader.setFloatUniform("uPullSquash", (float) pullX, (float) pullY, (float) squashX, (float) squashY);
            shader.setFloatUniform("uTint", r, g, b, (float) fill);
            shader.setFloatUniform("uExtra", (float) glow, shaderAtlas != null ? 1f : 0f, 0f, 0f);
            // Two float4 a star: (x, y, size, cos), (sin, icon, halo, front); the rest far away.
            java.util.Arrays.fill(starUniforms, 0f);
            System.arraycopy(stars, 0, starUniforms, 0, Math.min(starCount, ProfileGiftDropShaders.MAX_STARS) * ProfileGiftSparkles.STRIDE);
            shader.setFloatUniform("uStars", starUniforms);
            shader.setFloatUniform("uStarCount", Math.min(starCount, ProfileGiftDropShaders.MAX_STARS));
            paint.setAlpha((int) (255 * Math.min(1.0, alpha)));
            final float side = drawSide();
            // The caller restores the canvas, also if this throws.
            canvas.scale(u, u);
            canvas.drawRect(-side, -side, side, side, paint);
            return true;
        }

        @RequiresApi(33)
        private void setIcon(Bitmap icon) {
            final Bitmap bitmap = icon != null ? icon : Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
            final BitmapShader child = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            // Sampled linearly, as iOS's sampler does: the default would follow the paint, which does not filter.
            child.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
            bodyShader.setInputShader("uIcon", child);
            frontShader.setInputShader("uIcon", child);
            shaderAtlas = icon;
        }

        /** Before Android 13: a tinted glass ball, its rim and its highlight, without the liquid. */
        private void drawFallbackBody(Canvas canvas) {
            final float rr = (float) (radius * u);
            if (fallbackPaint == null) {
                fallbackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                fallbackRim = new Paint(Paint.ANTI_ALIAS_FLAG);
                fallbackRim.setStyle(Paint.Style.STROKE);
                fallbackSpec = new Paint(Paint.ANTI_ALIAS_FLAG);
                fallbackGradient = new RadialGradient(0, 0, 1f, new int[] {Theme.multAlpha(gift.color, 0.35f), Theme.multAlpha(gift.color, 0.85f)}, new float[] {0.2f, 1f}, Shader.TileMode.CLAMP);
                fallbackPaint.setShader(fallbackGradient);
            }
            canvas.save();
            canvas.scale(rr, rr);
            fallbackPaint.setAlpha((int) (255 * Math.min(1.0, alpha) * (1.0 - dim)));
            canvas.drawCircle(0, 0, 1f, fallbackPaint);
            canvas.restore();
        }

        private void drawFallbackFront(Canvas canvas) {
            final float rr = (float) (radius * u);
            final int a = (int) (255 * Math.min(1.0, alpha));
            fallbackRim.setStrokeWidth(Math.max(1f, rr * 0.06f));
            fallbackRim.setColor(Color.WHITE);
            fallbackRim.setAlpha((int) (a * 0.25f));
            canvas.drawCircle(0, 0, rr - fallbackRim.getStrokeWidth() / 2f, fallbackRim);
            fallbackSpec.setColor(Color.WHITE);
            fallbackSpec.setAlpha((int) (a * 0.22f));
            canvas.save();
            canvas.translate(-0.42f * rr, -0.55f * rr);
            canvas.rotate(-37f);
            canvas.drawOval(-rr * 0.15f, -rr * 0.1f, rr * 0.15f, rr * 0.1f, fallbackSpec);
            canvas.restore();
        }
    }

    // The finger

    private final int touchSlop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
    private VelocityTracker velocityTracker;
    private boolean touching;
    private float touchStartX, touchStartY;
    private static final int SPIN_UNDECIDED = 0, SPIN_SPINNING = 1, SPIN_HANDED_OFF = 2;
    private int spinState;
    private MotionEvent spinDown;
    private View handOffTarget;

    @Override
    public void setTouchHandOffTarget(View target) {
        handOffTarget = target;
    }

    private boolean isInteractive() {
        return active && inputs.gates.isInteractive && shownFade > 0.99 && !gifts.isEmpty() && getAlpha() > 0.5f;
    }

    /** A touch-down on a drop takes it at once (the avatar's tap below does not fire). */
    private boolean onFrontTouch(MotionEvent event) {
        final int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (event.getX() < AndroidUtilities.dp(16) || !isInteractive() || orbit.hitTest(event.getX() / u, event.getY() / u) == null) {
                return false;
            }
            beginTouch(event);
            handle(orbit.drag(0, 0, touchStartX / u, touchStartY / u, time));
            frontView.getParent().requestDisallowInterceptTouchEvent(true);
            wake();
            return true;
        }
        return continueTouch(event);
    }

    /** Elsewhere in the gifts' area a horizontal drag spins the rings; a vertical one goes to the page's scroll. */
    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        final int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            final float cy = (float) (inputs.centerY * u);
            final boolean inSpinArea = event.getY() > cy - 120 * u && event.getY() < cy + 100 * u && event.getY() < expandY;
            if (event.getX() < AndroidUtilities.dp(16) || !isInteractive() || !inSpinArea) {
                return false;
            }
            beginTouch(event);
            spinState = SPIN_UNDECIDED;
            spinDown = MotionEvent.obtain(event);
            return true;
        }
        if (!touching) {
            return false;
        }
        if (spinState == SPIN_HANDED_OFF) {
            handOff(event);
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                endSpinTracking();
            }
            return true;
        }
        if (spinState == SPIN_UNDECIDED) {
            final float dx = event.getX() - touchStartX;
            final float dy = event.getY() - touchStartY;
            if (action == MotionEvent.ACTION_MOVE && Math.hypot(dx, dy) > touchSlop) {
                if (Math.abs(dx) > Math.abs(dy)) {
                    spinState = SPIN_SPINNING;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    handle(orbit.drag(0, 0, touchStartX / u, touchStartY / u, time));
                } else {
                    spinState = SPIN_HANDED_OFF;
                    handOff(spinDown);
                    handOff(event);
                    return true;
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                // A tap in the gifts' area that took no drop: the page gets it as it would have.
                handOff(spinDown);
                handOff(event);
                endSpinTracking();
                return true;
            } else {
                velocityTracker.addMovement(event);
                return true;
            }
        }
        final boolean result = continueTouch(event);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            endSpinTracking();
        }
        return result;
    }

    private void handOff(MotionEvent event) {
        if (handOffTarget == null || event == null) {
            return;
        }
        final int[] from = new int[2];
        final int[] to = new int[2];
        getLocationInWindow(from);
        handOffTarget.getLocationInWindow(to);
        final MotionEvent copy = MotionEvent.obtain(event);
        copy.offsetLocation(from[0] - to[0], from[1] - to[1]);
        handOffTarget.dispatchTouchEvent(copy);
        copy.recycle();
    }

    private void endSpinTracking() {
        if (spinDown != null) {
            spinDown.recycle();
            spinDown = null;
        }
        spinState = SPIN_UNDECIDED;
        touching = false;
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    private void beginTouch(MotionEvent event) {
        touching = true;
        touchStartX = event.getX();
        touchStartY = event.getY();
        if (velocityTracker != null) {
            velocityTracker.recycle();
        }
        velocityTracker = VelocityTracker.obtain();
        velocityTracker.addMovement(event);
    }

    private boolean continueTouch(MotionEvent event) {
        if (!touching) {
            return false;
        }
        if (velocityTracker != null) {
            velocityTracker.addMovement(event);
        }
        final double tx = (event.getX() - touchStartX) / u;
        final double ty = (event.getY() - touchStartY) / u;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                if (orbit.hasTouch()) {
                    orbit.drag(tx, ty, touchStartX / u, touchStartY / u, time);
                }
                wake();
                return true;
            case MotionEvent.ACTION_UP: {
                touching = false;
                double vx = 0, vy = 0;
                if (velocityTracker != null) {
                    velocityTracker.computeCurrentVelocity(1000);
                    vx = velocityTracker.getXVelocity() / u;
                    vy = velocityTracker.getYVelocity() / u;
                    velocityTracker.recycle();
                    velocityTracker = null;
                }
                if (orbit.hasTouch()) {
                    handle(orbit.release(tx, ty, vx, vy, time));
                }
                wake();
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                cancelTouch();
                return true;
        }
        return true;
    }

    /** A grab or a spin ends (the drops stop taking touches); a drag handed off to the page's scroll goes on. */
    private void cancelOrbitTouch() {
        if (spinState == SPIN_HANDED_OFF) {
            orbit.cancelTouch();
            return;
        }
        cancelTouch();
    }

    private void cancelTouch() {
        touching = false;
        orbit.cancelTouch();
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
        if (spinDown != null) {
            spinDown.recycle();
            spinDown = null;
        }
        spinState = SPIN_UNDECIDED;
    }

    /** The haptics and a tap's gift. */
    private void handle(ProfileOrbit.TouchEvent event) {
        if (event == null) {
            return;
        }
        try {
            switch (event.type) {
                case ProfileOrbit.TouchEvent.GRABBED:
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
                    break;
                case ProfileOrbit.TouchEvent.SPIN_STARTED:
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
                    break;
                case ProfileOrbit.TouchEvent.RELEASED:
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
                    break;
                case ProfileOrbit.TouchEvent.TAPPED:
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
                    final Gift gift = giftsById.get(event.id);
                    if (gift != null) {
                        onGiftClick(gift);
                    }
                    break;
                case ProfileOrbit.TouchEvent.SPIN_RELEASED:
                    if (event.fast) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
                    }
                    break;
            }
        } catch (Exception ignore) {
        }
    }

    @Override
    public Gift getGiftUnder(float x, float y) {
        final String id = orbit.hitTest(x / u, y / u);
        return id != null ? giftsById.get(id) : null;
    }
}
