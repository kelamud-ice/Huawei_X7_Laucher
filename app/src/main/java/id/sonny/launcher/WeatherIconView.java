package id.sonny.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Ikon cuaca line-art detail, transparan, bergerak sekali lalu berhenti. */
public class WeatherIconView extends View {
    public int code = 3;
    private long start = System.currentTimeMillis();
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    public WeatherIconView(Context c) { super(c); }
    public void setCode(int c) { code = c; start = System.currentTimeMillis(); invalidate(); }

    private void cloud(Canvas cv, float cx, float cy, float s) {
        Path path = new Path();
        path.moveTo(cx - 1.5f * s, cy + 0.7f * s);
        path.arcTo(cx - 1.9f * s, cy - 0.1f * s, cx - 0.7f * s, cy + 0.9f * s, 90, 160, false);
        path.arcTo(cx - 1.1f * s, cy - 1.0f * s, cx + 0.5f * s, cy + 0.5f * s, 180, 150, false);
        path.arcTo(cx + 0.3f * s, cy - 0.6f * s, cx + 1.7f * s, cy + 0.8f * s, 220, 140, false);
        path.lineTo(cx - 1.5f * s, cy + 0.7f * s);
        path.close();
        cv.drawPath(path, p);
    }

    private void sun(Canvas cv, float cx, float cy, float r, float t) {
        cv.drawCircle(cx, cy, r, p);
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4 + t * Math.PI / 2;
            cv.drawLine(cx + (float) Math.cos(a) * r * 1.35f, cy + (float) Math.sin(a) * r * 1.35f,
                    cx + (float) Math.cos(a) * r * 1.8f, cy + (float) Math.sin(a) * r * 1.8f, p);
        }
    }

    @Override protected void onDraw(Canvas cv) {
        float t = Math.min(1f, (System.currentTimeMillis() - start) / 3000f);
        float w = getWidth(), h = getHeight();
        float cx = w / 2f, cy = h / 2f;
        p.setColor(Color.WHITE);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(2.5f, h * 0.045f));
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        float s = h * 0.26f;
        if (code == 0) {
            sun(cv, cx, cy, h * 0.24f, t);
        } else if (code <= 2) {
            sun(cv, cx + s * 1.1f, cy - s * 0.9f, s * 0.75f, t);
            cloud(cv, cx - s * 0.3f, cy + s * 0.4f, s);
        } else {
            cloud(cv, cx, cy - s * 0.3f, s * 1.15f);
            if (code >= 45 && code <= 48) {
                for (int i = 0; i < 3; i++) {
                    float y = cy + s * (0.9f + i * 0.45f);
                    cv.drawLine(cx - s * 1.2f, y, cx + s * 1.2f, y, p);
                }
            } else if (code >= 71 && code <= 77) {
                for (int i = -1; i <= 1; i++) {
                    float x = cx + i * s * 1.1f, y = cy + s * 1.25f;
                    for (int k = 0; k < 3; k++) {
                        double a = k * Math.PI / 3;
                        cv.drawLine(x - (float) Math.cos(a) * s * 0.35f, y - (float) Math.sin(a) * s * 0.35f,
                                x + (float) Math.cos(a) * s * 0.35f, y + (float) Math.sin(a) * s * 0.35f, p);
                    }
                }
            } else if (code >= 95) {
                Path bolt = new Path();
                bolt.moveTo(cx + s * 0.25f, cy + s * 0.55f);
                bolt.lineTo(cx - s * 0.45f, cy + s * 1.45f);
                bolt.lineTo(cx - s * 0.02f, cy + s * 1.45f);
                bolt.lineTo(cx - s * 0.3f, cy + s * 2.05f);
                bolt.lineTo(cx + s * 0.65f, cy + s * 1.1f);
                bolt.lineTo(cx + s * 0.18f, cy + s * 1.1f);
                bolt.close(); cv.drawPath(bolt, p);
            } else if (code >= 51) {
                int drops = code >= 80 ? 3 : 2;
                for (int i = 0; i < drops; i++) {
                    float x = cx + (i - (drops - 1) / 2f) * s * 1.15f;
                    float y = cy + s * 0.95f + Math.min(t, 0.6f) * s * 0.35f;
                    Path drop = new Path();
                    drop.moveTo(x, y);
                    drop.quadTo(x - s * 0.32f, y + s * 0.55f, x, y + s * 0.72f);
                    drop.quadTo(x + s * 0.32f, y + s * 0.55f, x, y);
                    cv.drawPath(drop, p);
                }
            }
        }
        if (t < 1f) postInvalidateDelayed(16);
    }
}
