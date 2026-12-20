package com.aria.companion.client.render;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Matrix3f;
import org.joml.Vector3f;

/**
 * Immutable, pre-baked per-face-UV skeletal mesh loaded from a compact runtime JSON exported from
 * a Blockbench Generic Model ({@code .bbmodel}).
 *
 * <p>Converts Blockbench right-handed coordinates ({@code +Y} up, {@code -Z} front, {@code +X}
 * character right, 16 units/block) into Mojmap 1.21.1 entity-model space via
 * {@code T(x, y, z) = (-x, 24 - y, z) / 16} ({@code det = +1}, preserving CCW outward winding) and
 * Euler {@code ZYX} conjugation {@code (-rx, -ry, +rz)}. Static per-cube rotations are baked into
 * bone-local flat {@code float[]} buffers at load time so rendering allocates zero objects.
 */
@OnlyIn(Dist.CLIENT)
public final class RiggedCompanionMesh {
    public static final int FORMAT_VERSION = 1;
    public static final int MAX_JSON_BYTES = 2 * 1024 * 1024;
    public static final int MAX_BONES = 128;
    public static final int MAX_CUBES = 2048;
    public static final int QUAD_STRIDE = 23; // nx, ny, nz + 4 * (x, y, z, u, v)

    public static final byte SLOT_NONE = 0;
    public static final byte SLOT_EYES = 1;
    public static final byte SLOT_MOUTH = 2;

    private static final float INV_16 = 1.0F / 16.0F;
    private static final float UV_INSET_TEXELS = 1.0e-4F;

    private final String name;
    private final int textureWidth;
    private final int textureHeight;
    private final int totalCubes;
    private final int totalQuads;
    private final CompanionExpression defaultExpression;
    private final BoneData[] bones;
    private final Map<String, Integer> boneIndexByName;
    private final ExpressionData[] expressions;
    private final float[] blinkHalfEyesUv;
    private final float[] eyesClosedEyesUv;
    private final Anchor rightGrip;
    private final Anchor leftGrip;

    private RiggedCompanionMesh(
            String name,
            int textureWidth,
            int textureHeight,
            int totalCubes,
            int totalQuads,
            CompanionExpression defaultExpression,
            BoneData[] bones,
            Map<String, Integer> boneIndexByName,
            ExpressionData[] expressions,
            float[] blinkHalfEyesUv,
            float[] eyesClosedEyesUv,
            Anchor rightGrip,
            Anchor leftGrip) {
        this.name = name;
        this.textureWidth = textureWidth;
        this.textureHeight = textureHeight;
        this.totalCubes = totalCubes;
        this.totalQuads = totalQuads;
        this.defaultExpression = defaultExpression;
        this.bones = bones;
        this.boneIndexByName = boneIndexByName;
        this.expressions = expressions;
        this.blinkHalfEyesUv = blinkHalfEyesUv;
        this.eyesClosedEyesUv = eyesClosedEyesUv;
        this.rightGrip = rightGrip;
        this.leftGrip = leftGrip;
    }

    public String name() {
        return this.name;
    }

    public int textureWidth() {
        return this.textureWidth;
    }

    public int textureHeight() {
        return this.textureHeight;
    }

    public int boneCount() {
        return this.bones.length;
    }

    public int totalCubes() {
        return this.totalCubes;
    }

    public int totalQuads() {
        return this.totalQuads;
    }

    public CompanionExpression defaultExpression() {
        return this.defaultExpression;
    }

    public int boneIndex(String boneName) {
        Integer idx = this.boneIndexByName.get(boneName);
        return idx != null ? idx : -1;
    }

    BoneData[] bones() {
        return this.bones;
    }

    ExpressionData expression(CompanionExpression expr) {
        return expr == null ? null : this.expressions[expr.ordinal()];
    }

    float[] blinkHalfEyesUv() {
        return this.blinkHalfEyesUv;
    }

    float[] eyesClosedEyesUv() {
        return this.eyesClosedEyesUv;
    }

    public Anchor rightGrip() {
        return this.rightGrip;
    }

    public Anchor leftGrip() {
        return this.leftGrip;
    }

    /** Loads and bakes a mesh from a classpath resource path (e.g. {@code assets/aria/models/entity/ember_v2.json}). */
    public static RiggedCompanionMesh loadClasspath(String resourcePath) throws IOException {
        Objects.requireNonNull(resourcePath, "resourcePath");
        try (InputStream in = RiggedCompanionMesh.class.getClassLoader().getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new IOException("Missing rigged model resource on classpath: " + resourcePath);
            }
            return load(in);
        }
    }

    /** Loads, validates, and bakes a mesh from a UTF-8 JSON stream (capped at {@link #MAX_JSON_BYTES}). */
    public static RiggedCompanionMesh load(InputStream in) throws IOException {
        Objects.requireNonNull(in, "in");
        ByteArrayOutputStream out = new ByteArrayOutputStream(65536);
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = in.read(buf)) != -1) {
            total += n;
            if (total > MAX_JSON_BYTES) {
                throw new IOException("Rigged model JSON exceeds max size of " + MAX_JSON_BYTES + " bytes");
            }
            out.write(buf, 0, n);
        }
        return parse(out.toString(StandardCharsets.UTF_8));
    }

    /** Parses, validates, and bakes a mesh from a JSON string. */
    public static RiggedCompanionMesh parse(String json) {
        JsonObject root = JsonParser.parseString(Objects.requireNonNull(json, "json")).getAsJsonObject();
        int version = root.get("format_version").getAsInt();
        if (version != FORMAT_VERSION) {
            throw new IllegalArgumentException("Unsupported rigged model format_version: " + version);
        }
        String name = root.has("name") ? root.get("name").getAsString() : "companion";
        JsonArray texSize = root.getAsJsonArray("texture_size");
        if (texSize == null || texSize.size() != 2) {
            throw new IllegalArgumentException("texture_size must have 2 elements");
        }
        int texW = texSize.get(0).getAsInt();
        int texH = texSize.get(1).getAsInt();
        if (texW < 16 || texW > 2048 || texH < 16 || texH > 2048) {
            throw new IllegalArgumentException("Invalid texture_size: " + texW + "x" + texH);
        }

        CompanionExpression defExpr = root.has("default_expression")
                ? CompanionExpression.fromId(root.get("default_expression").getAsString())
                : CompanionExpression.GENTLE_SMILE;
        if (defExpr == null) {
            defExpr = CompanionExpression.GENTLE_SMILE;
        }

        JsonArray bonesArr = root.getAsJsonArray("bones");
        if (bonesArr == null || bonesArr.isEmpty() || bonesArr.size() > MAX_BONES) {
            throw new IllegalArgumentException("Invalid bone count: " + (bonesArr == null ? 0 : bonesArr.size()));
        }

        int boneCount = bonesArr.size();
        BoneData[] bones = new BoneData[boneCount];
        float[][] bbPivots = new float[boneCount][3];
        Map<String, Integer> indexByName = new HashMap<>(boneCount * 2);

        Matrix3f cubeRot = new Matrix3f();
        Vector3f tmp = new Vector3f();
        int totalCubes = 0;
        int totalQuads = 0;

        for (int bi = 0; bi < boneCount; bi++) {
            JsonObject bo = bonesArr.get(bi).getAsJsonObject();
            String bName = bo.get("name").getAsString();
            if (bName.isBlank() || indexByName.containsKey(bName)) {
                throw new IllegalArgumentException("Duplicate or blank bone name: " + bName);
            }
            int parentIdx = -1;
            if (bo.has("parent") && !bo.get("parent").isJsonNull()) {
                String pName = bo.get("parent").getAsString();
                Integer p = indexByName.get(pName);
                if (p == null) {
                    throw new IllegalArgumentException(
                            "Bone '" + bName + "' references missing or non-preceding parent '" + pName + "'");
                }
                parentIdx = p;
            }
            float[] piv = readVec3(bo.getAsJsonArray("pivot"), bName + ".pivot");
            bbPivots[bi] = piv;
            float restOffX;
            float restOffY;
            float restOffZ;
            if (parentIdx < 0) {
                restOffX = -piv[0] * INV_16;
                restOffY = (24.0F - piv[1]) * INV_16;
                restOffZ = piv[2] * INV_16;
            } else {
                float[] pp = bbPivots[parentIdx];
                restOffX = -(piv[0] - pp[0]) * INV_16;
                restOffY = -(piv[1] - pp[1]) * INV_16;
                restOffZ = (piv[2] - pp[2]) * INV_16;
            }
            float[] bbRot = bo.has("rot") ? readVec3(bo.getAsJsonArray("rot"), bName + ".rot") : new float[3];
            float restRx = -bbRot[0] * Mth.DEG_TO_RAD;
            float restRy = -bbRot[1] * Mth.DEG_TO_RAD;
            float restRz = bbRot[2] * Mth.DEG_TO_RAD;
            boolean defVis = !bo.has("visible") || bo.get("visible").getAsBoolean();

            JsonArray cubesArr = bo.has("cubes") ? bo.getAsJsonArray("cubes") : null;
            int quadCount = 0;
            if (cubesArr != null) {
                for (JsonElement ce : cubesArr) {
                    JsonObject faces = ce.getAsJsonObject().getAsJsonObject("faces");
                    if (faces != null) {
                        quadCount += faces.size();
                    }
                }
            }
            float[] quadData = new float[quadCount * QUAD_STRIDE];
            byte[] quadSlots = null;
            int qi = 0;

            if (cubesArr != null) {
                for (JsonElement ce : cubesArr) {
                    totalCubes++;
                    if (totalCubes > MAX_CUBES) {
                        throw new IllegalArgumentException("Rigged model exceeds MAX_CUBES=" + MAX_CUBES);
                    }
                    JsonObject co = ce.getAsJsonObject();
                    String cName = co.has("name") ? co.get("name").getAsString() : ("cube_" + totalCubes);
                    float[] frm = readVec3(co.getAsJsonArray("from"), cName + ".from");
                    float[] to = readVec3(co.getAsJsonArray("to"), cName + ".to");
                    if (to[0] < frm[0] - 1e-5F || to[1] < frm[1] - 1e-5F || to[2] < frm[2] - 1e-5F) {
                        throw new IllegalArgumentException("Inverted cube bounds on " + cName);
                    }
                    boolean hasRot = co.has("rot");
                    float[] orig = null;
                    if (hasRot) {
                        float[] cr = readVec3(co.getAsJsonArray("rot"), cName + ".rot");
                        orig = co.has("origin")
                                ? readVec3(co.getAsJsonArray("origin"), cName + ".origin")
                                : new float[] {
                                    0.5F * (frm[0] + to[0]),
                                    0.5F * (frm[1] + to[1]),
                                    0.5F * (frm[2] + to[2])
                                };
                        cubeRot.rotationZYX(
                                cr[2] * Mth.DEG_TO_RAD,
                                cr[1] * Mth.DEG_TO_RAD,
                                cr[0] * Mth.DEG_TO_RAD);
                    }
                    byte slot = SLOT_NONE;
                    if (co.has("uv_slot") && !co.get("uv_slot").isJsonNull()) {
                        String sn = co.get("uv_slot").getAsString();
                        if ("eyes".equals(sn)) {
                            slot = SLOT_EYES;
                        } else if ("mouth".equals(sn)) {
                            slot = SLOT_MOUTH;
                        }
                    }
                    JsonObject faces = co.getAsJsonObject("faces");
                    if (faces == null) {
                        continue;
                    }
                    for (Map.Entry<String, JsonElement> fe : faces.entrySet()) {
                        float[] uv = readNormalizedUv(fe.getValue().getAsJsonArray(), texW, texH, cName + "." + fe.getKey());
                        bakeFace(fe.getKey(), frm, to, hasRot, orig, cubeRot, piv, uv, quadData, qi * QUAD_STRIDE, tmp);
                        if (slot != SLOT_NONE) {
                            if (quadSlots == null) {
                                quadSlots = new byte[quadCount];
                            }
                            quadSlots[qi] = slot;
                        }
                        qi++;
                    }
                }
            }
            totalQuads += qi;
            bones[bi] = new BoneData(
                    bName, parentIdx, restOffX, restOffY, restOffZ, restRx, restRy, restRz, defVis, qi, quadData, quadSlots);
            indexByName.put(bName, bi);
        }

        // Expressions & blink-half override
        ExpressionData[] expressions = new ExpressionData[CompanionExpression.count()];
        float[] blinkHalfEyes = null;
        float[] eyesClosedEyes = null;
        if (root.has("expressions")) {
            JsonObject exprObj = root.getAsJsonObject("expressions");
            for (Map.Entry<String, JsonElement> ee : exprObj.entrySet()) {
                String key = ee.getKey();
                JsonObject eo = ee.getValue().getAsJsonObject();
                ExpressionData parsed = parseExpression(key, eo, texW, texH, indexByName);
                if ("blink_half".equals(key)) {
                    blinkHalfEyes = parsed.eyesUv;
                    continue;
                }
                CompanionExpression ce = CompanionExpression.fromId(key);
                if (ce != null) {
                    expressions[ce.ordinal()] = parsed;
                    if (ce == CompanionExpression.EYES_CLOSED) {
                        eyesClosedEyes = parsed.eyesUv;
                    }
                }
            }
        }

        Anchor rightGrip = null;
        Anchor leftGrip = null;
        if (root.has("anchors")) {
            JsonObject anc = root.getAsJsonObject("anchors");
            if (anc.has("right_grip")) {
                rightGrip = parseAnchor("right_grip", anc.getAsJsonObject("right_grip"), indexByName, bbPivots);
            }
            if (anc.has("left_grip")) {
                leftGrip = parseAnchor("left_grip", anc.getAsJsonObject("left_grip"), indexByName, bbPivots);
            }
        }

        return new RiggedCompanionMesh(
                name,
                texW,
                texH,
                totalCubes,
                totalQuads,
                defExpr,
                bones,
                indexByName,
                expressions,
                blinkHalfEyes,
                eyesClosedEyes,
                rightGrip,
                leftGrip);
    }

    private static ExpressionData parseExpression(
            String key, JsonObject eo, int texW, int texH, Map<String, Integer> indexByName) {
        float[] eyesUv = null;
        float[] mouthUv = null;
        if (eo.has("uv_slots")) {
            JsonObject slots = eo.getAsJsonObject("uv_slots");
            if (slots.has("eyes")) {
                eyesUv = readNormalizedUv(slots.getAsJsonArray("eyes"), texW, texH, "expr." + key + ".eyes");
            }
            if (slots.has("mouth")) {
                mouthUv = readNormalizedUv(slots.getAsJsonArray("mouth"), texW, texH, "expr." + key + ".mouth");
            }
        }
        List<Integer> idxs = new ArrayList<>();
        List<float[]> posList = new ArrayList<>();
        List<float[]> rotList = new ArrayList<>();
        if (eo.has("bones")) {
            JsonObject bo = eo.getAsJsonObject("bones");
            for (Map.Entry<String, JsonElement> be : bo.entrySet()) {
                Integer bi = indexByName.get(be.getKey());
                if (bi == null) {
                    continue;
                }
                JsonObject spec = be.getValue().getAsJsonObject();
                float[] p = spec.has("pos") ? readVec3(spec.getAsJsonArray("pos"), key + "." + be.getKey() + ".pos") : new float[3];
                float[] r = spec.has("rot") ? readVec3(spec.getAsJsonArray("rot"), key + "." + be.getKey() + ".rot") : new float[3];
                idxs.add(bi);
                posList.add(new float[] {-p[0] * INV_16, -p[1] * INV_16, p[2] * INV_16});
                rotList.add(new float[] {-r[0] * Mth.DEG_TO_RAD, -r[1] * Mth.DEG_TO_RAD, r[2] * Mth.DEG_TO_RAD});
            }
        }
        int k = idxs.size();
        int[] boneIdx = new int[k];
        float[] posMc = new float[k * 3];
        float[] rotMc = new float[k * 3];
        for (int i = 0; i < k; i++) {
            boneIdx[i] = idxs.get(i);
            System.arraycopy(posList.get(i), 0, posMc, i * 3, 3);
            System.arraycopy(rotList.get(i), 0, rotMc, i * 3, 3);
        }
        return new ExpressionData(eyesUv, mouthUv, boneIdx, posMc, rotMc);
    }

    private static Anchor parseAnchor(
            String name, JsonObject ao, Map<String, Integer> indexByName, float[][] bbPivots) {
        String bName = ao.get("bone").getAsString();
        Integer bi = indexByName.get(bName);
        if (bi == null) {
            throw new IllegalArgumentException("Anchor '" + name + "' references unknown bone '" + bName + "'");
        }
        float[] pos = readVec3(ao.getAsJsonArray("pos"), "anchor." + name);
        float[] piv = bbPivots[bi];
        return new Anchor(
                bi,
                -(pos[0] - piv[0]) * INV_16,
                -(pos[1] - piv[1]) * INV_16,
                (pos[2] - piv[2]) * INV_16);
    }

    private static void bakeFace(
            String face,
            float[] frm,
            float[] to,
            boolean hasRot,
            float[] orig,
            Matrix3f cubeRot,
            float[] bonePivot,
            float[] uv,
            float[] out,
            int base,
            Vector3f tmp) {
        float x0 = frm[0], y0 = frm[1], z0 = frm[2];
        float x1 = to[0], y1 = to[1], z1 = to[2];
        float nx, ny, nz;
        float c0x, c0y, c0z, c1x, c1y, c1z, c2x, c2y, c2z, c3x, c3y, c3z;
        switch (face) {
            case "north" -> {
                nx = 0; ny = 0; nz = -1;
                c0x = x1; c0y = y1; c0z = z0;
                c1x = x1; c1y = y0; c1z = z0;
                c2x = x0; c2y = y0; c2z = z0;
                c3x = x0; c3y = y1; c3z = z0;
            }
            case "south" -> {
                nx = 0; ny = 0; nz = 1;
                c0x = x0; c0y = y1; c0z = z1;
                c1x = x0; c1y = y0; c1z = z1;
                c2x = x1; c2y = y0; c2z = z1;
                c3x = x1; c3y = y1; c3z = z1;
            }
            case "east" -> {
                nx = 1; ny = 0; nz = 0;
                c0x = x1; c0y = y1; c0z = z1;
                c1x = x1; c1y = y0; c1z = z1;
                c2x = x1; c2y = y0; c2z = z0;
                c3x = x1; c3y = y1; c3z = z0;
            }
            case "west" -> {
                nx = -1; ny = 0; nz = 0;
                c0x = x0; c0y = y1; c0z = z0;
                c1x = x0; c1y = y0; c1z = z0;
                c2x = x0; c2y = y0; c2z = z1;
                c3x = x0; c3y = y1; c3z = z1;
            }
            case "up" -> {
                nx = 0; ny = 1; nz = 0;
                c0x = x0; c0y = y1; c0z = z0;
                c1x = x0; c1y = y1; c1z = z1;
                c2x = x1; c2y = y1; c2z = z1;
                c3x = x1; c3y = y1; c3z = z0;
            }
            case "down" -> {
                nx = 0; ny = -1; nz = 0;
                c0x = x0; c0y = y0; c0z = z1;
                c1x = x0; c1y = y0; c1z = z0;
                c2x = x1; c2y = y0; c2z = z0;
                c3x = x1; c3y = y0; c3z = z1;
            }
            default -> throw new IllegalArgumentException("Unknown cube face: " + face);
        }
        tmp.set(nx, ny, nz);
        if (hasRot) {
            cubeRot.transform(tmp);
            tmp.normalize();
        }
        out[base] = -tmp.x;
        out[base + 1] = -tmp.y;
        out[base + 2] = tmp.z;

        writeVertex(c0x, c0y, c0z, uv[0], uv[1], hasRot, orig, cubeRot, bonePivot, out, base + 3, tmp);
        writeVertex(c1x, c1y, c1z, uv[0], uv[3], hasRot, orig, cubeRot, bonePivot, out, base + 8, tmp);
        writeVertex(c2x, c2y, c2z, uv[2], uv[3], hasRot, orig, cubeRot, bonePivot, out, base + 13, tmp);
        writeVertex(c3x, c3y, c3z, uv[2], uv[1], hasRot, orig, cubeRot, bonePivot, out, base + 18, tmp);
    }

    private static void writeVertex(
            float x,
            float y,
            float z,
            float u,
            float v,
            boolean hasRot,
            float[] orig,
            Matrix3f cubeRot,
            float[] bonePivot,
            float[] out,
            int off,
            Vector3f tmp) {
        if (hasRot) {
            tmp.set(x - orig[0], y - orig[1], z - orig[2]);
            cubeRot.transform(tmp);
            x = tmp.x + orig[0];
            y = tmp.y + orig[1];
            z = tmp.z + orig[2];
        }
        out[off] = -(x - bonePivot[0]) * INV_16;
        out[off + 1] = -(y - bonePivot[1]) * INV_16;
        out[off + 2] = (z - bonePivot[2]) * INV_16;
        out[off + 3] = u;
        out[off + 4] = v;
    }

    private static float[] readVec3(JsonArray arr, String label) {
        if (arr == null || arr.size() != 3) {
            throw new IllegalArgumentException(label + " must be a 3-element array");
        }
        float[] v = new float[3];
        for (int i = 0; i < 3; i++) {
            v[i] = arr.get(i).getAsFloat();
            if (!Float.isFinite(v[i])) {
                throw new IllegalArgumentException("Non-finite float in " + label);
            }
        }
        return v;
    }

    private static float[] readNormalizedUv(JsonArray arr, int texW, int texH, String label) {
        if (arr == null || arr.size() != 4) {
            throw new IllegalArgumentException(label + " UV must have 4 elements");
        }
        float u0 = arr.get(0).getAsFloat();
        float v0 = arr.get(1).getAsFloat();
        float u1 = arr.get(2).getAsFloat();
        float v1 = arr.get(3).getAsFloat();
        if (!Float.isFinite(u0) || !Float.isFinite(v0) || !Float.isFinite(u1) || !Float.isFinite(v1)
                || u0 < 0.0F || u1 > texW || v0 < 0.0F || v1 > texH || u0 >= u1 || v0 >= v1) {
            throw new IllegalArgumentException("Invalid UV rect on " + label + ": [" + u0 + "," + v0 + "," + u1 + "," + v1 + "]");
        }
        return new float[] {
            (u0 + UV_INSET_TEXELS) / texW,
            (v0 + UV_INSET_TEXELS) / texH,
            (u1 - UV_INSET_TEXELS) / texW,
            (v1 - UV_INSET_TEXELS) / texH
        };
    }

    @OnlyIn(Dist.CLIENT)
    static final class BoneData {
        final String name;
        final int parentIndex;
        final float restOffX;
        final float restOffY;
        final float restOffZ;
        final float restRx;
        final float restRy;
        final float restRz;
        final boolean defaultVisible;
        final int quadCount;
        final float[] quadData;
        final byte[] quadSlots;

        BoneData(
                String name,
                int parentIndex,
                float restOffX,
                float restOffY,
                float restOffZ,
                float restRx,
                float restRy,
                float restRz,
                boolean defaultVisible,
                int quadCount,
                float[] quadData,
                byte[] quadSlots) {
            this.name = name;
            this.parentIndex = parentIndex;
            this.restOffX = restOffX;
            this.restOffY = restOffY;
            this.restOffZ = restOffZ;
            this.restRx = restRx;
            this.restRy = restRy;
            this.restRz = restRz;
            this.defaultVisible = defaultVisible;
            this.quadCount = quadCount;
            this.quadData = quadData;
            this.quadSlots = quadSlots;
        }
    }

    @OnlyIn(Dist.CLIENT)
    static final class ExpressionData {
        final float[] eyesUv;
        final float[] mouthUv;
        final int[] boneIdx;
        final float[] posMc;
        final float[] rotMc;

        ExpressionData(float[] eyesUv, float[] mouthUv, int[] boneIdx, float[] posMc, float[] rotMc) {
            this.eyesUv = eyesUv;
            this.mouthUv = mouthUv;
            this.boneIdx = boneIdx;
            this.posMc = posMc;
            this.rotMc = rotMc;
        }
    }

    @OnlyIn(Dist.CLIENT)
    public record Anchor(int boneIndex, float localX, float localY, float localZ) {}
}
