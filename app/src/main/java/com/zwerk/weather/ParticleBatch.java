package com.zwerk.weather;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.Build;

/**
 * Collects soft weather particles and draws them as one textured triangle mesh.
 *
 * <p>A full-screen {@code Path} of rain streaks is rasterized on the CPU into a screen-sized
 * mask, then allocated and uploaded as a new texture every frame. A mesh that samples a tiny
 * shared sprite costs a single small GPU draw instead, and also gives each streak a fading tail.
 */
final class ParticleBatch {
    private static final int CELL = 32;
    private static final int SPRITE_WIDTH = CELL * 2;
    private static final int SPRITE_HEIGHT = CELL * 2;
    /** Sprite cores fill this share of their cell; the rest is the antialiased falloff. */
    private static final float CORE = 0.62f;
    private static final int MAX_QUADS = 4096;
    private static Bitmap sprite;

    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private float[] vertices = new float[0];
    private float[] texture = new float[0];
    private int[] colors = new int[0];
    private short[] indices = new short[0];
    private int quads;

    ParticleBatch() {
        paint.setShader(new BitmapShader(sprite(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
    }

    void begin(int expectedQuads) {
        quads = 0;
        ensureCapacity(Math.min(MAX_QUADS, Math.max(1, expectedQuads)));
    }

    /** Adds a streak whose head is at {@code (headX, headY)} and whose tail fades out. */
    void addStreak(float tailX, float tailY, float headX, float headY, float width, int color) {
        if (Color.alpha(color) == 0 || !reserve()) return;
        float dx = headX - tailX;
        float dy = headY - tailY;
        float length = (float) Math.sqrt(dx * dx + dy * dy);
        if (length < 0.01f) return;
        float half = width * 0.5f / CORE;
        float normalX = -dy / length * half;
        float normalY = dx / length * half;
        float capX = dx / length * width * 0.5f;
        float capY = dy / length * width * 0.5f;
        put(tailX - capX + normalX, tailY - capY + normalY,
                tailX - capX - normalX, tailY - capY - normalY,
                headX + capX - normalX, headY + capY - normalY,
                headX + capX + normalX, headY + capY + normalY,
                0.5f, 0.5f, CELL - 0.5f, SPRITE_HEIGHT - 0.5f, color);
    }

    void addDisc(float x, float y, float radius, int color) {
        addCell(x, y, radius / CORE, CELL + 0.5f, 0.5f, SPRITE_WIDTH - 0.5f, CELL - 0.5f, color);
    }

    /** Adds a wide radial glow that fades to nothing at {@code radius}. */
    void addGlow(float x, float y, float radius, int color) {
        addCell(x, y, radius, CELL + 0.5f, CELL + 0.5f,
                SPRITE_WIDTH - 0.5f, SPRITE_HEIGHT - 0.5f, color);
    }

    void draw(Canvas canvas) {
        if (quads == 0) return;
        if (Build.VERSION.SDK_INT >= 29 || !canvas.isHardwareAccelerated()) {
            canvas.drawVertices(Canvas.VertexMode.TRIANGLES, quads * 8, vertices, 0, texture, 0,
                    colors, 0, indices, 0, quads * 6, paint);
        } else {
            drawPrimitives(canvas);
        }
        quads = 0;
    }

    /** Android 9 cannot draw meshes on a hardware canvas, so it gets batched GPU primitives. */
    private void drawPrimitives(Canvas canvas) {
        Shader shader = paint.getShader();
        paint.setShader(null);
        paint.setAntiAlias(true);
        for (int i = 0; i < quads; i++) {
            int v = i * 8;
            paint.setColor(colors[i * 4]);
            float left = (vertices[v] + vertices[v + 2]) * 0.5f;
            float top = (vertices[v + 1] + vertices[v + 3]) * 0.5f;
            float right = (vertices[v + 4] + vertices[v + 6]) * 0.5f;
            float bottom = (vertices[v + 5] + vertices[v + 7]) * 0.5f;
            if (texture[v] < CELL) {
                float width = (float) Math.hypot(vertices[v] - vertices[v + 2],
                        vertices[v + 1] - vertices[v + 3]) * CORE;
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(width);
                canvas.drawLine(left, top, right, bottom, paint);
            } else {
                float radius = Math.abs(vertices[v + 2] - vertices[v]) * 0.5f;
                boolean glow = texture[v + 1] > CELL;
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle((vertices[v] + vertices[v + 2]) * 0.5f, (top + bottom) * 0.5f,
                        glow ? radius * 0.6f : radius * CORE, paint);
            }
        }
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.FILL);
        paint.setAntiAlias(false);
        paint.setShader(shader);
    }

    private void addCell(float x, float y, float half,
            float u0, float v0, float u1, float v1, int color) {
        if (Color.alpha(color) == 0 || half <= 0f || !reserve()) return;
        put(x - half, y - half, x + half, y - half, x + half, y + half, x - half, y + half,
                u0, v0, u1, v1, color);
    }

    private void put(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3,
            float u0, float v0, float u1, float v1, int color) {
        int v = quads * 8;
        vertices[v] = x0;
        vertices[v + 1] = y0;
        vertices[v + 2] = x1;
        vertices[v + 3] = y1;
        vertices[v + 4] = x2;
        vertices[v + 5] = y2;
        vertices[v + 6] = x3;
        vertices[v + 7] = y3;
        texture[v] = u0;
        texture[v + 1] = v0;
        texture[v + 2] = u1;
        texture[v + 3] = v0;
        texture[v + 4] = u1;
        texture[v + 5] = v1;
        texture[v + 6] = u0;
        texture[v + 7] = v1;
        int c = quads * 4;
        colors[c] = color;
        colors[c + 1] = color;
        colors[c + 2] = color;
        colors[c + 3] = color;
        quads++;
    }

    private boolean reserve() {
        if (quads >= MAX_QUADS) return false;
        if (quads * 6 >= indices.length) ensureCapacity(Math.min(MAX_QUADS, quads * 2 + 16));
        return true;
    }

    private void ensureCapacity(int capacity) {
        int current = indices.length / 6;
        if (current >= capacity) return;
        vertices = java.util.Arrays.copyOf(vertices, capacity * 8);
        texture = java.util.Arrays.copyOf(texture, capacity * 8);
        colors = java.util.Arrays.copyOf(colors, capacity * 4);
        indices = java.util.Arrays.copyOf(indices, capacity * 6);
        for (int i = current; i < capacity; i++) {
            int index = i * 6;
            int vertex = i * 4;
            indices[index] = (short) vertex;
            indices[index + 1] = (short) (vertex + 1);
            indices[index + 2] = (short) (vertex + 2);
            indices[index + 3] = (short) vertex;
            indices[index + 4] = (short) (vertex + 2);
            indices[index + 5] = (short) (vertex + 3);
        }
    }

    private static synchronized Bitmap sprite() {
        if (sprite != null && !sprite.isRecycled()) return sprite;
        int[] pixels = new int[SPRITE_WIDTH * SPRITE_HEIGHT];
        for (int y = 0; y < SPRITE_HEIGHT; y++) {
            for (int x = 0; x < SPRITE_WIDTH; x++) {
                float alpha;
                if (x < CELL) {
                    float across = Math.abs((x + 0.5f) / CELL * 2f - 1f);
                    float along = (y + 0.5f) / SPRITE_HEIGHT;
                    float tail = 0.16f + 0.84f * smoothstep(0f, 0.82f, along);
                    float cap = 1f - smoothstep(0.94f, 1f, along);
                    alpha = edge(across) * tail * cap;
                } else {
                    float dx = (x - CELL + 0.5f) / CELL * 2f - 1f;
                    float dy = ((y % CELL) + 0.5f) / CELL * 2f - 1f;
                    float distance = (float) Math.sqrt(dx * dx + dy * dy);
                    if (y < CELL) {
                        alpha = edge(distance);
                    } else {
                        float falloff = Math.max(0f, 1f - distance);
                        alpha = falloff * falloff;
                    }
                }
                pixels[y * SPRITE_WIDTH + x] = Color.argb(Math.round(alpha * 255f), 255, 255, 255);
            }
        }
        sprite = Bitmap.createBitmap(pixels, SPRITE_WIDTH, SPRITE_HEIGHT, Bitmap.Config.ARGB_8888);
        return sprite;
    }

    private static float edge(float distance) {
        return 1f - smoothstep(CORE - 0.30f, 0.94f, distance);
    }

    private static float smoothstep(float from, float to, float value) {
        float t = Math.max(0f, Math.min(1f, (value - from) / (to - from)));
        return t * t * (3f - 2f * t);
    }
}
