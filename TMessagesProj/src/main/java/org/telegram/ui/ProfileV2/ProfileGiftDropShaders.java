package org.telegram.ui.ProfileV2;

/**
 * The gifts' drops in AGSL (Android 13+): Telegram-iOS's {@code ProfileScreen/MetalResources/ProfileGiftDrop.metal},
 * ported function for function. The body (the haze, the shade behind the avatar, the glow, the halo, the stars behind
 * the gift), the front over the gift's sticker (the stars before it, the glass) and the drops' light on the avatar's rim.
 * <p>
 * Differences forced by AGSL, none of them visible:
 * <ul>
 * <li>Coordinates are the drop's own, in the orbit's points from its middle: the view draws each drop with its canvas
 * translated to the drop and scaled to pixels, so the Metal vertex stage's {@code localPosition / scale − centre} is
 * the fragment's coordinate as it comes.</li>
 * <li>AGSL has no derivatives: {@code fwidth(d)} of a distance measured in points is one pixel in points
 * ({@code uAa}, which the view passes).</li>
 * <li>The stars come as two {@code float4} a star in a uniform array of 16 (the snow globe's count), and loops run
 * over constant bounds.</li>
 * <li>The body's halo fade and alpha floor that Metal applies only on macOS are left out, as on iOS.</li>
 * <li>The symbol's atlas (64, 32 and 16 px levels in a row, 2 px apart, 118 × 64) is a child shader sampled in pixels.</li>
 * </ul>
 */
final class ProfileGiftDropShaders {

    private ProfileGiftDropShaders() {
    }

    static final int MAX_STARS = 16;

    private static final String COMMON =
        "uniform float4 uGeometry;\n" + // x: radius, y: pixels per point, z: one pixel in points (fwidth), w: 0
        "uniform float4 uMotion;\n" + // time, the flow's phase, the edge's wobble, the shade behind the avatar
        "uniform float4 uPullSquash;\n" + // the liquid's pull, a neighbour's dent
        "uniform float4 uTint;\n" + // the gift's colour, fill (1, up to 2.2 held)
        "uniform float4 uExtra;\n" + // glow, whether the atlas has the symbol
        "uniform float4 uStars[32];\n" +
        "uniform float uStarCount;\n" +
        "uniform shader uIcon;\n" +
        "\n" +
        "float sat(float x) { return clamp(x, 0.0, 1.0); }\n" +
        "\n" +
        "float hash(float2 p) {\n" +
        "    p = fract(p * float2(123.34, 456.21));\n" +
        "    p += dot(p, p + 45.32);\n" +
        "    return fract(p.x * p.y);\n" +
        "}\n" +
        "\n" +
        "float noise(float2 p) {\n" +
        "    float2 i = floor(p);\n" +
        "    float2 f = fract(p);\n" +
        "    float2 u = f * f * (3.0 - 2.0 * f);\n" +
        "    return mix(mix(hash(i), hash(i + float2(1.0, 0.0)), u.x), mix(hash(i + float2(0.0, 1.0)), hash(i + float2(1.0, 1.0)), u.x), u.y);\n" +
        "}\n" +
        "\n" +
        "float fbm(float2 p) {\n" +
        "    float sum = 0.0;\n" +
        "    float amp = 0.5;\n" +
        "    float2x2 turn = float2x2(1.6, 1.2, -1.2, 1.6);\n" +
        "    for (int k = 0; k < 3; k++) {\n" +
        "        sum += amp * noise(p);\n" +
        "        p = turn * p + float2(1.7, 9.2);\n" +
        "        amp *= 0.5;\n" +
        "    }\n" +
        "    return sum;\n" +
        "}\n" +
        "\n" +
        // The edge's breathing by angle.
        "float edgeWobble(float a, float phase, float wobble) {\n" +
        "    float k = 0.050 * sin(2.0 * a + 0.90 * phase)\n" +
        "            + 0.032 * sin(3.0 * a - 1.30 * phase + 1.0)\n" +
        "            + 0.008 * sin(4.0 * a + 1.70 * phase + 2.0);\n" +
        "    return 1.0 + wobble * k;\n" +
        "}\n" +
        "\n" +
        // The drop's shape at a point: stretched along the pull, a neighbour's dent, the breathing edge; the distance to
        // the edge in points, so the rim stays a pixel however it is pulled. Out: p, d, rho, r, follow, side, stretch.
        "void dropShape(float2 q, float radius, float flow, float wobble, float2 pull, float2 squash,\n" +
        "               out float2 sp, out float sd, out float srho, out float sr, out float sfollow, out float2 sside, out float sstretch) {\n" +
        "    float pullLength = length(pull);\n" +
        "    float2 way = pullLength > 0.01 ? pull / pullLength : float2(1.0, 0.0);\n" +
        "    sside = float2(-way.y, way.x);\n" +
        "    sstretch = min(pullLength / radius, 0.8);\n" +
        "    sfollow = 0.45;\n" +
        "    float st = sstretch;\n" +
        "    float along = 1.0 + 0.7 * st;\n" +
        "    float across = 1.0 + 0.3 * st;\n" +
        "    float u = (dot(q, way) - sfollow * pullLength) / radius;\n" +
        "    float ur = u / along;\n" +
        "    ur -= 0.12 * st * ur * ur;\n" +
        "    float vr = dot(q, sside) / radius * across;\n" +
        "    sp = (ur * way + vr * sside) * radius;\n" +
        "    float ju = (1.0 - 0.24 * st * ur) / along;\n" +
        "    float jv = across;\n" +
        "    float dent = length(squash);\n" +
        "    if (dent > 0.001) {\n" +
        "        float2 toward = squash / dent;\n" +
        "        float bumpAlong = dot(sp, toward) / radius;\n" +
        "        float bump = smoothstep(0.2, 1.0, bumpAlong);\n" +
        "        sp += toward * radius * dent * (1.6 * bump) - sp * dent * 0.25;\n" +
        "    }\n" +
        "    float len = length(sp);\n" +
        "    sr = radius * edgeWobble(atan(sp.y, sp.x), flow, wobble);\n" +
        "    float2 n = len > 1e-3 ? sp / len : float2(0.0, -1.0);\n" +
        "    float grad = max(length(float2(dot(n, way) * ju, dot(n, sside) * jv)), 0.3);\n" +
        "    sd = (len - sr) / grad;\n" +
        "    srho = sat(len / sr);\n" +
        "}\n" +
        "\n" +
        "float edgeCoverage(float distance) {\n" +
        "    float width = max(uGeometry.z, 1e-4);\n" +
        "    return 1.0 - smoothstep(-width, width, distance);\n" +
        "}\n" +
        "\n" +
        // The haze at a point: how much, and its shade.
        "float smoke(float2 p, float radius, float flow, float rho, float3 tint, out float3 color) {\n" +
        "    float2 uv = p / radius;\n" +
        "    float drift = flow * 0.35;\n" +
        "    float2 warp = float2(fbm(uv * 1.7 + float2(0.0, drift)), fbm(uv * 1.7 + float2(5.2, -drift)));\n" +
        "    float cloud = smoothstep(0.35, 0.80, fbm(uv * 2.2 + warp * 1.5 - drift * 0.6));\n" +
        "    color = mix(tint, mix(tint, float3(1.0), 0.18), warp.y);\n" +
        "    float rim = smoothstep(0.30, 1.0, rho);\n" +
        "    return sat(pow(rim, 1.6) * 0.75 + cloud * (0.30 + 0.45 * rho));\n" +
        "}\n" +
        "\n" +
        // The snow globe's stars, behind (layer 0) or before (layer 1) the gift: the symbol's white silhouette from the
        // atlas over a soft halo of the gift's colour.
        "float4 stars(float2 e, float3 tint, float scale, float layer) {\n" +
        "    float4 acc = float4(0.0);\n" +
        "    for (int i = 0; i < 16; i++) {\n" +
        "        float4 a = uStars[i * 2];\n" +
        "        float4 b = uStars[i * 2 + 1];\n" +
        "        float isFront = b.w > 0.5 ? 1.0 : 0.0;\n" +
        "        float size = a.z;\n" +
        "        float2 d = e - a.xy;\n" +
        "        float reach = size * 1.3;\n" +
        "        if (float(i) < uStarCount && isFront == layer && abs(d.x) <= reach && abs(d.y) <= reach) {\n" +
        "            float h = sat(1.0 - length(d) / reach);\n" +
        "            float haloA = b.z * h * h;\n" +
        "            float cs = a.w;\n" +
        "            float sn = b.x;\n" +
        "            float2 local = float2(cs * d.x + sn * d.y, -sn * d.x + cs * d.y) / size + 0.5;\n" +
        "            float iconA = 0.0;\n" +
        "            if (uExtra.y > 0.5 && local.x > 0.0 && local.y > 0.0 && local.x < 1.0 && local.y < 1.0) {\n" +
        "                float px = size * scale;\n" +
        "                float levelSize = px > 32.0 ? 64.0 : (px > 16.0 ? 32.0 : 16.0);\n" +
        "                float levelX = px > 32.0 ? 0.0 : (px > 16.0 ? 66.0 : 100.0);\n" +
        "                float2 texel = 0.5 + local * (levelSize - 1.0);\n" +
        "                iconA = float(uIcon.eval(float2(levelX + texel.x, texel.y)).a) * b.y;\n" +
        "            }\n" +
        "            float4 star = float4(tint * haloA, haloA);\n" +
        "            star = float4(iconA) + star * (1.0 - iconA);\n" +
        "            acc = star + acc * (1.0 - star.a);\n" +
        "        }\n" +
        "    }\n" +
        "    return acc;\n" +
        "}\n" +
        "\n" +
        // Where the stars float: with the gift, as the drop's middle does.
        "float2 starSpace(float2 q, float2 pull, float follow, float2 side, float stretch, float rho, float2 p, float radius, float time) {\n" +
        "    float2 e = q - pull * follow;\n" +
        "    e += side * dot(e, side) * 0.1 * stretch;\n" +
        "    e *= 0.98 + 0.02 * rho * rho;\n" +
        "    e += float2(sin(p.y / radius * 2.8 + time * 1.1), cos(p.x / radius * 2.5 + time * 0.9)) * radius * 0.01;\n" +
        "    return e;\n" +
        "}\n";

    /** The drop's body: the haze over the scene as it is, the shade behind the avatar, the glow, the halo, the stars behind the gift. */
    static final String BODY = COMMON +
        "\n" +
        "half4 main(float2 q) {\n" +
        "    float radius = uGeometry.x;\n" +
        "    float scale = uGeometry.y;\n" +
        "    float time = uMotion.x;\n" +
        "    float flow = uMotion.y;\n" +
        "    float wobble = uMotion.z;\n" +
        "    float dim = uMotion.w;\n" +
        "    float2 pull = uPullSquash.xy;\n" +
        "    float2 squash = uPullSquash.zw;\n" +
        "    float3 tint = uTint.rgb;\n" +
        "    float fill = uTint.w;\n" +
        "    float glow = uExtra.x;\n" +
        "\n" +
        "    float2 sp; float sd; float srho; float sr; float sfollow; float2 sside; float sstretch;\n" +
        "    dropShape(q, radius, flow, wobble, pull, squash, sp, sd, srho, sr, sfollow, sside, sstretch);\n" +
        "    float inside = edgeCoverage(sd);\n" +
        "    float haloWidth = clamp(radius * 0.12, 2.0, 4.5);\n" +
        "    if (sd > haloWidth * 5.0) {\n" +
        "        return half4(0.0);\n" +
        "    }\n" +
        "    float halo = exp(-max(sd, 0.0) / (haloWidth * (1.0 + 1.2 * glow))) * (0.18 + 0.18 * glow) * (1.0 - inside);\n" +
        "    if (inside <= 0.0) {\n" +
        "        return half4(half3(tint * halo), half(halo));\n" +
        "    }\n" +
        "    float rho = srho;\n" +
        "    float3 smokeColor;\n" +
        "    float amount = smoke(sp, radius, flow, rho, tint, smokeColor);\n" +
        "    float a = min(amount * 0.9 * fill, 0.95);\n" +
        "    float3 color = smokeColor * a * (1.0 - dim);\n" +
        "    float alpha = 1.0 - (1.0 - a) * (1.0 - dim);\n" +
        "    color += smokeColor * glow * (0.07 + 0.11 * (1.0 - rho * rho));\n" +
        "\n" +
        "    float2 e = starSpace(q, pull, sfollow, sside, sstretch, rho, sp, radius, time);\n" +
        "    float4 back = stars(e, tint, scale, 0.0);\n" +
        "    float veil = min(amount * 0.45 * fill, 0.7);\n" +
        "    back.rgb = mix(back.rgb, smokeColor * back.a, veil);\n" +
        "    color = back.rgb + color * (1.0 - back.a);\n" +
        "    alpha = back.a + alpha * (1.0 - back.a);\n" +
        "\n" +
        "    float3 bodyColor = color * inside + tint * halo;\n" +
        "    float bodyAlpha = alpha * inside + halo;\n" +
        "    return half4(half3(bodyColor), half(bodyAlpha));\n" +
        "}\n";

    /**
     * The drop's front, over the gift's sticker: the stars before the gift, the glass (a thin rim lit from the top left,
     * the groove under it, the glint, the oval specular, the bounce, the fresnel), the shade below and the glow.
     */
    static final String FRONT = COMMON +
        "\n" +
        "half4 main(float2 q) {\n" +
        "    float radius = uGeometry.x;\n" +
        "    float scale = uGeometry.y;\n" +
        "    float time = uMotion.x;\n" +
        "    float flow = uMotion.y;\n" +
        "    float wobble = uMotion.z;\n" +
        "    float dim = uMotion.w;\n" +
        "    float2 pull = uPullSquash.xy;\n" +
        "    float2 squash = uPullSquash.zw;\n" +
        "    float3 tint = uTint.rgb;\n" +
        "    float fill = uTint.w;\n" +
        "    float glow = uExtra.x;\n" +
        "\n" +
        "    float2 sp; float sd; float srho; float sr; float sfollow; float2 sside; float sstretch;\n" +
        "    dropShape(q, radius, flow, wobble, pull, squash, sp, sd, srho, sr, sfollow, sside, sstretch);\n" +
        "    float inside = edgeCoverage(sd);\n" +
        "    if (inside <= 0.0) {\n" +
        "        return half4(0.0);\n" +
        "    }\n" +
        "    float rho = srho;\n" +
        "\n" +
        "    float2 e = starSpace(q, pull, sfollow, sside, sstretch, rho, sp, radius, time);\n" +
        "    float4 front = stars(e, tint, scale, 1.0);\n" +
        "    float giftAlpha = front.a;\n" +
        "\n" +
        "    float3 smokeColor;\n" +
        "    float amount = smoke(sp, radius, flow, rho, tint, smokeColor);\n" +
        "    float3 body = mix(front.rgb, smokeColor * giftAlpha, min(amount * 0.45 * fill, 0.7));\n" +
        "\n" +
        "    float edge = max(-sd, 0.0);\n" +
        "    float held = sat(fill - 1.0);\n" +
        "    float2 dir = normalize(sp + float2(0.0, -1e-4));\n" +
        "    float lit = sat(dot(dir, normalize(float2(-0.55, -0.83))) * 0.5 + 0.5);\n" +
        "    lit *= lit;\n" +
        "    float width = mix(clamp(radius * 0.06, 1.3, 2.2), 2.0, held);\n" +
        "    float rimMidpoint = width * 0.5;\n" +
        "    float rimProfile = smoothstep(0.0, rimMidpoint, edge) * (1.0 - smoothstep(rimMidpoint, rimMidpoint + width, edge));\n" +
        "    float rim = rimProfile * (0.06 + 0.2 * lit) * (1.0 - 0.35 * held);\n" +
        "    float groove = smoothstep(width * 0.5, width, edge) * (1.0 - smoothstep(width, width * 2.7, edge));\n" +
        "    float glint = smoothstep(width * 0.7, width * 1.3, edge) * (1.0 - smoothstep(width * 1.3, width * 3.0, edge)) * lit * lit * 0.1 * (1.0 - 0.6 * held);\n" +
        "    float2 hq = sp - float2(-0.42, -0.55) * sr;\n" +
        "    hq = float2(hq.x * 0.8 + hq.y * 0.6, -hq.x * 0.6 + hq.y * 0.8);\n" +
        "    hq.x /= 1.5;\n" +
        "    float hr = clamp(sr * 0.1, 1.8, mix(5.0, 3.5, held));\n" +
        "    float spec = exp(-dot(hq, hq) / (hr * hr)) * mix(0.22, 0.14, held);\n" +
        "    float2 bq = sp - float2(0.42, 0.52) * sr;\n" +
        "    float br = clamp(sr * 0.22, 3.0, 10.0);\n" +
        "    float bounce = exp(-dot(bq, bq) / (br * br)) * 0.05;\n" +
        "    float fres = exp(-edge / 5.0) * 0.06 * (1.0 - 0.5 * held);\n" +
        "    float shine = rim + glint + spec + bounce + fres;\n" +
        "    float shade = 0.1 * rho * rho * sat(dot(dir, float2(0.45, 0.89))) + 0.05 * groove * (1.0 - 0.6 * lit);\n" +
        "\n" +
        "    float3 color = (body + shine) * (1.0 - dim);\n" +
        "    color += tint * glow * (0.18 * exp(-rho * rho * 2.5) + 0.04) * (1.0 - 0.7 * giftAlpha);\n" +
        "    float colorAlpha = max(color.r, max(color.g, color.b));\n" +
        "    float alpha = max(colorAlpha, 1.0 - (1.0 - giftAlpha) * (1.0 - shade));\n" +
        "    return half4(half3(color * inside), half(alpha * inside));\n" +
        "}\n";

    static final int MAX_LIGHTS = 12;

    /**
     * The drops' light on the round avatar's rim: a drop nearby lights an arc of the edge on its side in its colour, a thin
     * band at the edge and a soft wash inside. Coordinates are the avatar's own, in points from its middle. Two
     * {@code float4} a drop: x, y, radius, strength; r, g, b, 0. Drawn additively (plus).
     */
    static final String LIGHT =
        "uniform float uRadius;\n" +
        "uniform float4 uDrops[24];\n" +
        "uniform float uCount;\n" +
        "\n" +
        "half4 main(float2 p) {\n" +
        "    float sd = length(p) - uRadius;\n" +
        "    float bandX = (sd + 0.9) / 1.1;\n" +
        "    float band = exp(-bandX * bandX);\n" +
        "    float inner = exp(-max(-sd, 0.0) / 14.0) * (1.0 - smoothstep(-0.6, 0.2, sd));\n" +
        "    if (band < 0.004 && inner < 0.004) {\n" +
        "        return half4(0.0);\n" +
        "    }\n" +
        "    float2 n = p / max(length(p), 1e-3);\n" +
        "    float3 light = float3(0.0);\n" +
        "    float3 wash = float3(0.0);\n" +
        "    for (int i = 0; i < 12; i++) {\n" +
        "        if (float(i) < uCount) {\n" +
        "            float4 a = uDrops[i * 2];\n" +
        "            float3 tint = uDrops[i * 2 + 1].rgb;\n" +
        "            float r = a.z;\n" +
        "            float2 to = a.xy;\n" +
        "            float far = max(length(to), 1.0);\n" +
        "            float gap = max(far - uRadius - r, 0.0);\n" +
        "            float near = exp(-gap / 24.0) * a.w;\n" +
        "            float halfAngle = asin(clamp(r / far, 0.0, 1.0)) + 0.5;\n" +
        "            float facing = dot(n, to / far);\n" +
        "            light += tint * smoothstep(cos(halfAngle), 1.0, facing) * near;\n" +
        "            wash += tint * smoothstep(cos(halfAngle + 0.4), 1.0, facing) * near;\n" +
        "        }\n" +
        "    }\n" +
        "    float3 c = clamp(light, 0.0, 1.0) * band * 1.8 + clamp(wash, 0.0, 1.0) * inner * 0.4;\n" +
        "    return half4(half3(c), 0.0);\n" +
        "}\n";

    /** How much stronger than the demo's the lens bends (iOS {@code profileGiftLensStrength}): 3.5 times. */
    static final double LENS_STRENGTH = 3.5;
    /** The middle's magnification, at most 0.7: past 1 the middle would sample the backdrop upside down. */
    static final double LENS_MAGNIFICATION = Math.min(0.34 * LENS_STRENGTH, 0.7);
    static final double LENS_RIM_PULL = 0.42 * LENS_STRENGTH;

    /** The factor a point at {@code rho} samples the backdrop at, from the middle (iOS {@code profileGiftLensProfile}). */
    static double lensProfile(double rho) {
        return 1.0 - LENS_MAGNIFICATION * (1.0 - rho * rho) + LENS_RIM_PULL * Math.pow(rho, 4.0);
    }

    /** How far beyond the drop the backdrop is sampled (points): a tenth above the largest shift. */
    static double lensAmount(double radius) {
        return radius * (LENS_RIM_PULL + 0.02) * 1.1;
    }

    /** The side of the lens's capture (points): the amount beyond the drop, in 32 pt steps so it keeps its size as the drop breathes. */
    static double lensSide(double radius) {
        return Math.max(32.0, Math.ceil((radius + lensAmount(radius) + 2.0) * 2.0 / 32.0) * 32.0);
    }

    /**
     * The drop's lens (iOS {@code profileGiftLensMapFragment} and {@code profileGiftLensMaskFragment} in one pass): the
     * backdrop behind the drop ({@code uBackdrop}, the capture in pixels) sampled through the drop. The middle magnifies,
     * towards the rim the backdrop is pulled in from further out and squeezed into a ring, the liquid sways it a little,
     * and the drop's shape masks it. iOS encodes the shift into a displacement map for Core Animation's filter; here the
     * shader samples the capture itself. {@code uLens}: the magnification, the rim's pull, the drop's centre (pixels).
     */
    static final String LENS =
        "uniform float4 uGeometry;\n" + // radius, pixels per point, one pixel in points, 0
        "uniform float4 uMotion;\n" + // time, the flow's phase, the edge's wobble, 0
        "uniform float4 uPullSquash;\n" +
        "uniform float4 uLens;\n" +
        "uniform shader uBackdrop;\n" +
        "\n" +
        COMMON.substring(COMMON.indexOf("float sat("), COMMON.indexOf("float hash(")) +
        COMMON.substring(COMMON.indexOf("float edgeWobble("), COMMON.indexOf("float smoke(")) +
        "half4 main(float2 position) {\n" +
        "    float scale = uGeometry.y;\n" +
        "    float2 q = (position - uLens.zw) / scale;\n" +
        "    float radius = uGeometry.x;\n" +
        "    float time = uMotion.x;\n" +
        "    float2 sp; float sd; float srho; float sr; float sfollow; float2 sside; float sstretch;\n" +
        "    dropShape(q, radius, uMotion.y, uMotion.z, uPullSquash.xy, uPullSquash.zw, sp, sd, srho, sr, sfollow, sside, sstretch);\n" +
        "    float inside = edgeCoverage(sd);\n" +
        "    if (inside <= 0.0) {\n" +
        "        return half4(0.0);\n" +
        "    }\n" +
        "    float rho = min(srho, 1.0);\n" +
        "    float rho2 = rho * rho;\n" +
        "    float lens = 1.0 - uLens.x * (1.0 - rho2) + uLens.y * rho2 * rho2;\n" +
        "    float2 uv = sp / radius;\n" +
        "    float2 sway = float2(sin(uv.y * 2.6 + time * 0.9), cos(uv.x * 2.3 - time * 0.8)) * radius * 0.02 * (0.3 + 0.7 * rho);\n" +
        "    float2 shift = sp * (lens - 1.0) + sway;\n" +
        "    return uBackdrop.eval(position + shift * scale) * half(inside);\n" +
        "}\n";

    /**
     * The drops' light on a glass button's edge (iOS {@code profileGiftLightFragment}'s button branch, {@code glassGlint}):
     * a drop nearby lights the rounded rectangle's edge on its side, seen from each point of the edge. In points, the box's
     * own: {@code uShape} the centre and half sides, {@code uExtra} pixels per point and the corner. Two {@code float4} a
     * drop: x, y, radius, strength; r, g, b, 0. Drawn additively (plus).
     */
    static final String GLINT =
        "uniform float4 uShape;\n" +
        "uniform float4 uExtra;\n" +
        "uniform float4 uDrops[24];\n" +
        "uniform float uCount;\n" +
        "\n" +
        "half4 main(float2 pixel) {\n" +
        "    float2 position = pixel / uExtra.x;\n" +
        "    float2 p = position - uShape.xy;\n" +
        "    float corner = uExtra.y;\n" +
        "    float2 q = abs(p) - uShape.zw + corner;\n" +
        "    float sd = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - corner;\n" +
        "    float bandX = (sd + 0.9) / 1.1;\n" +
        "    float band = exp(-bandX * bandX);\n" +
        "    float inner = exp(-max(-sd, 0.0) / 14.0) * (1.0 - smoothstep(-0.6, 0.2, sd));\n" +
        "    if (band < 0.004 && inner < 0.004) {\n" +
        "        return half4(0.0);\n" +
        "    }\n" +
        "    float2 s = float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);\n" +
        "    float2 n = (q.x > 0.0 && q.y > 0.0) ? normalize(q) * s : (q.x > q.y ? float2(s.x, 0.0) : float2(0.0, s.y));\n" +
        "    float3 light = float3(0.0);\n" +
        "    float3 wash = float3(0.0);\n" +
        "    for (int i = 0; i < 12; i++) {\n" +
        "        if (float(i) < uCount) {\n" +
        "            float4 a = uDrops[i * 2];\n" +
        "            float3 tint = uDrops[i * 2 + 1].rgb;\n" +
        "            float r = a.z;\n" +
        "            float2 to = a.xy - position;\n" +
        "            float far = max(length(to), 1.0);\n" +
        "            float gap = max(far - r, 0.0);\n" +
        "            float near = exp(-gap / 26.0) * a.w;\n" +
        "            float halfAngle = asin(clamp(r / far, 0.0, 1.0)) + 0.5;\n" +
        "            float facing = dot(n, to / far);\n" +
        "            light += tint * smoothstep(cos(halfAngle), 1.0, facing) * near;\n" +
        "            wash += tint * smoothstep(cos(halfAngle + 0.5), 1.0, facing) * near;\n" +
        "        }\n" +
        "    }\n" +
        "    float3 c = clamp(light, 0.0, 1.0) * band * 1.8 + clamp(wash, 0.0, 1.0) * inner * 0.4;\n" +
        "    return half4(half3(c), 0.0);\n" +
        "}\n";
}
