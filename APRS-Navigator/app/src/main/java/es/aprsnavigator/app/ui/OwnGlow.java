package es.aprsnavigator.app.ui;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;

/** Resplandor que distingue en el mapa a la estación conectada por Bluetooth. */
final class OwnGlow {
    private static final int COLOR = 0x00E5FF;
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float radius;

    OwnGlow(float density) {
        radius = 40f * density;
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(3f * density);
        ring.setColor(0xFF000000 | COLOR);
        ring.setShadowLayer(8f * density, 0f, 0f, 0xFF000000 | COLOR);
    }

    /** Se dibuja debajo del marcador propio. */
    void draw(Canvas canvas, float x, float y) {
        glow.setShader(new RadialGradient(x, y, radius,
                new int[]{0xF0000000 | COLOR, 0x90000000 | COLOR, COLOR},
                new float[]{0.25f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(x, y, radius, glow);
        canvas.drawCircle(x, y, radius * 0.45f, ring);
    }
}
