package id.sonny.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

/** Ikon cuaca animasi transparan, bergerak sekali lalu berhenti (tidak looping). */
public class WeatherIconView extends View {
    public int code = 3;
    private long start = System.currentTimeMillis();
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    public WeatherIconView(Context c) { super(c); }

    public void setCode(int c) { code = c; start = System.currentTimeMillis(); invalidate(); }

    @Override protected void onDraw(Canvas cv) {
        float t = Math.min(1f, (System.currentTimeMillis() - start) / 3000f);
        float w = getWidth(), h = getHeight();
        float cx = w / 2f, cy = h / 2f;
        p.setColor(Color.WHITE);
        if (code == 0) { // cerah: matahari berputar sekali
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(4f);
            cv.drawCircle(cx, cy, h * 0.22f, p);
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4 + t * Math.PI;
                cv.drawLine(cx + (float) Math.cos(a) * h * 0.30f, cy + (float) Math.sin(a) * h * 0.30f,
                        cx + (float) Math.cos(a) * h * 0.42f, cy + (float) Math.sin(a) * h * 0.42f, p);
            }
        } else { // awan melayang masuk sekali
            float dx = (1f - t) * -w * 0.3f;
            p.setStyle(Paint.Style.FILL);
            cv.drawCircle(cx - h * 0.22f + dx, cy, h * 0.24f, p);
            cv.drawCircle(cx + dx, cy - h * 0.12f, h * 0.30f, p);
            cv.drawCircle(cx + h * 0.24f + dx, cy, h * 0.22f, p);
            cv.drawRect(cx - h * 0.22f + dx, cy, cx + h * 0.24f + dx, cy + h * 0.22f, p);
            if (code >= 51) { // hujan jatuh sekali
                p.setStrokeWidth(4f); p.setStyle(Paint.Style.STROKE);
                for (int i = -1; i <= 1; i++) {
                    float x = cx + i * h * 0.22f;
                    float y = cy + h * 0.30f + Math.min(t, 0.6f) * h * 0.10f;
                    cv.drawLine(x, y, x - 6f, y + h * 0.16f, p);
                }
            }
            if (code >= 95) { // petir
                p.setColor(Color.rgb(255, 210, 60)); p.setStyle(Paint.Style.FILL);
                android.graphics.Path bolt = new android.graphics.Path();
                bolt.moveTo(cx + 6f, cy + h * 0.24f);
                bolt.lineTo(cx - 10f, cy + h * 0.46f);
                bolt.lineTo(cx, cy + h * 0.46f);
                bolt.lineTo(cx - 6f, cy + h * 0.62f);
                bolt.lineTo(cx + 14f, cy + h * 0.38f);
                bolt.lineTo(cx + 4f, cy + h * 0.38f);
                bolt.close(); cv.drawPath(bolt, p);
            }
        }
        if (t < 1f) postInvalidateDelayed(16);
    }
}
