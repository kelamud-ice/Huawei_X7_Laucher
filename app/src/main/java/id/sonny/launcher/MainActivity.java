package id.sonny.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    static class AppInfo {
        String label; ComponentName component; Drawable icon;
    }

    private SharedPreferences prefs;
    private final List<AppInfo> apps = new ArrayList<>();
    private final LruCache<String, Bitmap> iconCache = new LruCache<>(8 * 1024 * 1024);
    private FrameLayout root;
    private LinearLayout homeLayer;
    private LinearLayout drawerLayer;
    private LinearLayout pagesRow;
    private android.widget.HorizontalScrollView pager;
    private LinearLayout widgetPanel, leftBlockRef, rightBlockRef;
    private View foldOverlay;
    private View edgeLeft, edgeRight, edgeTop, edgeBottom;
    private LinearLayout dock;
    private LinearLayout dockRow;
    private TextView clockView;
    private TextView weatherView;
    private WeatherIconView weatherIconRef, forecastIcon1, forecastIcon2;
    private GlassVideoView videoView;
    private MediaPlayer player;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean drawerOpen = false;
    private boolean playedThisHome = false;
    private float downY;

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private boolean innerScreen() { return getResources().getDisplayMetrics().widthPixels > dp(600); }
    private int columns() { return innerScreen() ? 7 : 4; }
    private int glassAlpha() { return prefs.getInt("glass", 70); }
    private boolean showLabels() { return prefs.getBoolean("labels", false); }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("sonny", MODE_PRIVATE);
        // Status bar & navigation transparan penuh, konten di belakangnya.
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        loadApps();
        buildUi();
        startClock();
    }

    @Override protected void onResume() {
        foldPulse();
        super.onResume();
        playedThisHome = false;
        BadgeListener.onChange = () -> runOnUiThread(this::fillHome);
        handler.post(widthWatcher);
        maybePlayVideo(true);
    }

    @Override protected void onPause() {
        super.onPause();
        pauseVideo();
    }

    private int lastWidth = 0;
    private android.hardware.SensorManager sensorManager;
    private float lastHinge = -1f;
    private long lastHingeTime = 0;

    private final android.hardware.SensorEventListener hingeListener =
            new android.hardware.SensorEventListener() {
        public void onSensorChanged(android.hardware.SensorEvent e) {
            float angle = e.values[0];
            long now = System.currentTimeMillis();
            if (lastHinge >= 0 && now - lastHingeTime > 16) {
                float velocity = Math.abs(angle - lastHinge);
                // Blur mengikuti persentase bukaan: 0 derajat tertutup, 180 terbuka penuh.
                float openness = Math.max(0f, Math.min(1f, angle / 180f));
                float radius = Math.min(40f, (1f - openness) * 36f + velocity * 2f + 4f);
                applyFoldBlur(radius);
                handler.removeCallbacks(clearFoldBlur);
                handler.postDelayed(clearFoldBlur, 180);
            }
            lastHinge = angle; lastHingeTime = now;
        }
        public void onAccuracyChanged(android.hardware.Sensor sensor, int accuracy) {}
    };

    private final Runnable clearFoldBlur = () -> applyFoldBlur(0f);
    private int watchedWidth = 0;
    private final Runnable widthWatcher = new Runnable() {
        public void run() {
            int w = getResources().getDisplayMetrics().widthPixels;
            if (watchedWidth > 0 && Math.abs(w - watchedWidth) > dp(60)) {
                // Lebar layar berubah (fold/unfold): denyut frost kiri + blur.
foldPulse();
            }
            watchedWidth = w;
            handler.postDelayed(this, 90);
        }
    };

    private int[] frostColors() {
        int base = Color.rgb(180, 205, 240);
        try {
            android.graphics.drawable.Drawable d =
                    android.app.WallpaperManager.getInstance(this).getDrawable();
            if (d != null) {
                Bitmap b = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(b);
                d.setBounds(0, 0, 1, 1); d.draw(c);
                base = b.getPixel(0, 0);
            }
        } catch (Exception ignored) {}
        // Campur warna background dengan hitam agar frost gelap menyatu dengan wallpaper.
        int r = Color.red(base) / 3;
        int g = Color.green(base) / 3;
        int bl = Color.blue(base) / 3;
        return new int[]{Color.argb(215, r, g, bl), Color.argb(120, r, g, bl),
                Color.argb(40, r, g, bl), Color.TRANSPARENT};
    }

    private View edgeView(android.graphics.drawable.GradientDrawable.Orientation o) {
        View v = new View(this);
        v.setBackground(new android.graphics.drawable.GradientDrawable(o,
                new int[]{Color.argb(170, 0, 0, 0), Color.TRANSPARENT}));
        v.setAlpha(0f); v.setClickable(false);
        return v;
    }

    private final Runnable clearEdges = () -> edgeBlur(0f, 0f, 0f, 0f);

    private void edgeBlur(float left, float right, float top, float bottom) {
        if (edgeLeft == null) return;
        edgeLeft.setAlpha(left); edgeRight.setAlpha(right);
        edgeTop.setAlpha(top); edgeBottom.setAlpha(bottom);
    }

    private void fetchWeather() {
        new Thread(() -> {
            try {
                double lat = Double.parseDouble(prefs.getString("lat", "-2.21"));
                double lon = Double.parseDouble(prefs.getString("lon", "113.92"));
                android.location.LocationManager lm = (android.location.LocationManager)
                        getSystemService(LOCATION_SERVICE);
                if (checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED && lm != null) {
                    android.location.Location loc = lm.getLastKnownLocation(
                            android.location.LocationManager.NETWORK_PROVIDER);
                    if (loc != null && !prefs.contains("lat")) {
                        lat = loc.getLatitude(); lon = loc.getLongitude();
                        prefs.edit().putString("lat", "" + lat).putString("lon", "" + lon).apply();
                    }
                } else {
                    requestPermissions(new String[]{
                            android.Manifest.permission.ACCESS_COARSE_LOCATION,
                            "android.permission.POST_NOTIFICATIONS"}, 7);
                }
                String url = "https://api.open-meteo.com/v1/forecast?latitude=" + lat
                        + "&longitude=" + lon + "&current=temperature_2m,weather_code&hourly=temperature_2m,weather_code&forecast_days=2";
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                        new java.net.URL(url).openConnection();
                conn.setConnectTimeout(8000); conn.setReadTimeout(8000);
                java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder(); String line;
                while ((line = br.readLine()) != null) sb.append(line);
                org.json.JSONObject cur = new org.json.JSONObject(sb.toString())
                        .getJSONObject("current");
                double temp = cur.getDouble("temperature_2m");
                int code = cur.getInt("weather_code");
                String desc = code == 0 ? "CERAH" : code <= 3 ? "BERAWAN"
                        : code <= 48 ? "BERKABUT" : code <= 67 ? "HUJAN"
                        : code <= 77 ? "SALJU" : code <= 82 ? "HUJAN DERAS" : "BADAI PETIR";
                String text = "\u25CF CUACA · " + desc + " · " + Math.round(temp) + "\u00B0C";
                try {
                    org.json.JSONObject hourly = new org.json.JSONObject(sb.toString()).getJSONObject("hourly");
                    org.json.JSONArray times = hourly.getJSONArray("time");
                    org.json.JSONArray temps = hourly.getJSONArray("temperature_2m");
                    org.json.JSONArray codes = hourly.getJSONArray("weather_code");
                    String nowHour = new SimpleDateFormat("yyyy-MM-dd'T'HH", Locale.ROOT).format(new Date());
                    for (int i = 0; i < times.length(); i++) {
                        if (times.getString(i).startsWith(nowHour)) {
                            for (int k = 1; k <= 2 && i + k < times.length(); k++) {
                                int c2 = codes.getInt(i + k);
                                String d2 = c2 == 0 ? "CERAH" : c2 <= 3 ? "BERAWAN" : c2 <= 48 ? "BERKABUT"
                                        : c2 <= 67 ? "HUJAN" : c2 <= 82 ? "HUJAN DERAS" : "BADAI";
                                prefs.edit().putInt("weatherCode" + k, c2).apply();
                                text += "\n+" + k + " JAM · " + d2 + " · "
                                        + Math.round(temps.getDouble(i + k)) + "\u00B0C";
                            }
                            break;
                        }
                    }
                } catch (Exception ignored2) {}
                String prev = prefs.getString("weatherDesc", "");
                prefs.edit().putInt("weatherCode", code).putString("weatherText", text)
                        .putString("weatherDesc", desc).apply();
                try {
                    android.media.session.MediaSessionManager msm =
                            (android.media.session.MediaSessionManager)
                                    getSystemService(MEDIA_SESSION_SERVICE);
                    java.util.List<android.media.session.MediaController> sessions =
                            msm.getActiveSessions(null);
                    if (!sessions.isEmpty()) {
                        android.media.MediaMetadata md = sessions.get(0).getMetadata();
                        if (md != null) {
                            String title = md.getString(android.media.MediaMetadata.METADATA_KEY_TITLE);
                            String artist = md.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST);
                            if (title != null) text += "\n\u25CF MUSIK · " + title
                                    + (artist != null ? " - " + artist : "");
                        }
                    }
                } catch (Exception ignored3) {}
                final String ftext = text;
                runOnUiThread(() -> { if (weatherView != null) weatherView.setText(ftext);
                    if (weatherIconRef != null) weatherIconRef.setCode(code);
                    if (forecastIcon1 != null) forecastIcon1.setCode(prefs.getInt("weatherCode1", 3));
                    if (forecastIcon2 != null) forecastIcon2.setCode(prefs.getInt("weatherCode2", 3)); });
                if (!prev.isEmpty() && !prev.equals(desc)) notifyWeather(desc, temp);
            } catch (Exception ignored) {}
        }).start();
    }

    private void notifyWeather(String desc, double temp) {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new android.app.NotificationChannel(
                    "cuaca", "Perubahan cuaca", android.app.NotificationManager.IMPORTANCE_DEFAULT));
            android.app.Notification n = new android.app.Notification.Builder(this, "cuaca")
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("Cuaca berubah: " + desc)
                    .setContentText("Sekarang " + Math.round(temp) + "\u00B0C di lokasimu")
                    .setAutoCancel(true).build();
            nm.notify(42, n);
        } catch (Exception ignored) {}
    }

    private void portalAnim() {
        if (homeLayer == null) return;
        homeLayer.setScaleX(0.82f); homeLayer.setScaleY(0.82f);
        homeLayer.setAlpha(0f);
        homeLayer.animate().scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(650)
                .setInterpolator(new android.view.animation.OvershootInterpolator(1.1f))
                .start();
    }

    private void foldPulse() {
        if (prefs.getBoolean("foldPortal", false)) { portalAnim(); return; }
        handler.postDelayed(() -> {
            android.animation.ValueAnimator pulse =
                    android.animation.ValueAnimator.ofFloat(40f, 0f);
            pulse.setDuration(900);
            pulse.setInterpolator(new android.view.animation.DecelerateInterpolator());
            pulse.addUpdateListener(a -> applyFoldBlur((Float) a.getAnimatedValue()));
            pulse.start();
        }, 140);
    }

    private void applyFoldBlur(float radius) {
        if (foldOverlay != null) {
            foldOverlay.bringToFront();
            foldOverlay.setAlpha(Math.min(0.9f, radius / 34f));
        }
        if (homeLayer == null) return;
        if (radius < 0.5f) {
            homeLayer.setRenderEffect(null);
            homeLayer.setScaleX(1f); homeLayer.setScaleY(1f);
            homeLayer.setAlpha(1f);
        } else {
            homeLayer.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                    radius, radius, android.graphics.Shader.TileMode.CLAMP));
            float scale = 1f - Math.min(0.03f, radius / 900f);
            homeLayer.setScaleX(scale); homeLayer.setScaleY(scale);
            homeLayer.setAlpha(1f - Math.min(0.18f, radius / 160f));
        }
    }

    private void startHingeSensor() {
        try {
            sensorManager = (android.hardware.SensorManager) getSystemService(SENSOR_SERVICE);
            android.hardware.Sensor hinge = sensorManager.getDefaultSensor(
                    android.hardware.Sensor.TYPE_HINGE_ANGLE);
            if (hinge != null) sensorManager.registerListener(hingeListener, hinge,
                    android.hardware.SensorManager.SENSOR_DELAY_FASTEST);
        } catch (Exception ignored) {}
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // Lipat/buka foldable: bangun ulang layout agar grid & ikon sesuai layar aktif.
        buildUi();
        foldPulse();
        android.animation.ValueAnimator pulse =
                android.animation.ValueAnimator.ofFloat(34f, 0f);
        pulse.setDuration(520);
        pulse.setInterpolator(new android.view.animation.DecelerateInterpolator());
        pulse.addUpdateListener(a -> applyFoldBlur((Float) a.getAnimatedValue()));
        pulse.start();
        maybePlayVideo(false);
    }

    @Override public void onBackPressed() {
        if (drawerOpen) toggleDrawer(false);
        // Di home screen, tombol back tidak keluar dari launcher.
    }

    private void loadApps() {
        PackageManager pm = getPackageManager();
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> list = pm.queryIntentActivities(intent, 0);
        apps.clear();
        for (ResolveInfo ri : list) {
            if (ri.activityInfo.packageName.equals(getPackageName())) continue;
            AppInfo a = new AppInfo();
            a.label = ri.loadLabel(pm).toString();
            a.component = new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
            a.icon = ri.loadIcon(pm);
            apps.add(a);
        }
        Collections.sort(apps, (x, y) -> x.label.compareToIgnoreCase(y.label));
    }

    private GradientDrawable darkGlass(int radiusDp) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.argb(210, 28, 28, 34), Color.argb(210, 12, 12, 16)});
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private android.graphics.drawable.Drawable liquidGlass(int radius) {
        GradientDrawable base = glass(radius);
        GradientDrawable spec = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.argb(130, 255, 255, 255), Color.argb(55, 255, 255, 255),
                        Color.argb(10, 255, 255, 255), Color.TRANSPARENT,
                        Color.argb(28, 255, 255, 255), Color.argb(48, 0, 0, 0)});
        spec.setCornerRadius(dp(radius));
        return new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{base, spec});
    }

    private GradientDrawable glass(int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(radius));
        g.setColor(Color.argb(glassAlpha(), 255, 255, 255));
        
        return g;
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(16, 34, 64));

        videoView = new GlassVideoView(this);
        videoView.setVisibility(View.GONE);
        root.addView(videoView, new FrameLayout.LayoutParams(-1, -1));

        homeLayer = new LinearLayout(this);
        homeLayer.setOrientation(LinearLayout.VERTICAL);
        homeLayer.setPadding(dp(20), dp(48), dp(20), dp(16));
        if (prefs.getBoolean("slideVertical", false)) {
            // Mode slide atas-bawah: seluruh home (jam, tanggal, judul, ikon, dock) ikut bergeser.
            ScrollView vscroll = new ScrollView(this);
            vscroll.setVerticalScrollBarEnabled(false);
            vscroll.setFadingEdgeLength(dp(50));
            vscroll.setVerticalFadingEdgeEnabled(true);
            vscroll.setPadding(0, dp(50), 0, dp(110));
            vscroll.setClipToPadding(true);
            vscroll.addView(homeLayer, new ScrollView.LayoutParams(-1, -2));
            final int[] lastY = new int[1];
            vscroll.setOnScrollChangeListener((v, x, y, ox, oy) -> {
                int dy = y - oy;
                float a = Math.min(0.85f, Math.abs(dy) / 40f);
                edgeBlur(0f, 0f, dy < 0 ? a : 0f, dy > 0 ? a : 0f);
                handler.removeCallbacks(clearEdges);
                handler.postDelayed(clearEdges, 220);
                syncGlassRects();
            });
            root.addView(vscroll, new FrameLayout.LayoutParams(-1, -1));
        } else {
            root.addView(homeLayer, new FrameLayout.LayoutParams(-1, -1));
        }
        foldOverlay = new View(this);
        android.graphics.drawable.GradientDrawable frost =
                new android.graphics.drawable.GradientDrawable(
                        innerScreen()
                            ? android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT
                            : android.graphics.drawable.GradientDrawable.Orientation.RIGHT_LEFT,
                        frostColors());
        foldOverlay.setBackground(frost);
        foldOverlay.setAlpha(0f);
        foldOverlay.setClickable(false);
        root.addView(foldOverlay, new FrameLayout.LayoutParams(-1, -1));
        edgeLeft = edgeView(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT);
        edgeRight = edgeView(android.graphics.drawable.GradientDrawable.Orientation.RIGHT_LEFT);
        edgeTop = edgeView(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM);
        edgeBottom = edgeView(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP);
        FrameLayout.LayoutParams el = new FrameLayout.LayoutParams(dp(56), -1);
        root.addView(edgeLeft, el);
        FrameLayout.LayoutParams er = new FrameLayout.LayoutParams(dp(56), -1);
        er.gravity = Gravity.RIGHT; root.addView(edgeRight, er);
        root.addView(edgeTop, new FrameLayout.LayoutParams(-1, dp(72)));
        FrameLayout.LayoutParams eb = new FrameLayout.LayoutParams(-1, dp(72));
        eb.gravity = Gravity.BOTTOM; root.addView(edgeBottom, eb);

        clockView = new TextView(this);
        clockView.setTextColor(Color.WHITE);
        clockView.setTextSize(44);
        clockView.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        clockView.setLetterSpacing(0.08f);
        clockView.setVisibility(View.GONE);

        TextView dateView = new TextView(this);
        dateView.setTextColor(Color.argb(230, 255, 255, 255));
        dateView.setTextSize(13);
        dateView.setTypeface(android.graphics.Typeface.MONOSPACE);
        dateView.setLetterSpacing(0.18f);
        dateView.setAllCaps(true);
        dateView.setText(new SimpleDateFormat("EEEE, d MMMM", new Locale("id", "ID")).format(new Date()));
        dateView.setVisibility(View.GONE);

        LinearLayout widget = new LinearLayout(this);
        widgetPanel = widget;
        widget.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(-1, -2);
        wp.topMargin = dp(18); wp.bottomMargin = dp(18);
        // Blok kiri: cuaca, blok kanan: jam dot-matrix, keduanya kaca transparan seperti dock.
        LinearLayout leftBlock = new LinearLayout(this);
        leftBlock.setOrientation(LinearLayout.VERTICAL);
        leftBlock.setBackground(liquidGlass(36));
        leftBlock.setElevation(dp(3));
        leftBlock.setPadding(dp(18), dp(16), dp(18), dp(16));
        WeatherIconView weatherIcon = new WeatherIconView(this);
        weatherIcon.setCode(prefs.getInt("weatherCode", 3));
        weatherIconRef = weatherIcon;
        leftBlock.addView(weatherIcon, new LinearLayout.LayoutParams(-1, dp(48)));
        weatherView = new TextView(this);
        weatherView.setText(prefs.getString("weatherText", "CUACA · MEMUAT..."));
        weatherView.setTextColor(Color.WHITE); weatherView.setTextSize(10); weatherView.setLineSpacing(0, 1.25f);
        weatherView.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        weatherView.setLetterSpacing(0.14f);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-2, -2);
        wlp.topMargin = dp(8);
        LinearLayout forecastRow = new LinearLayout(this);
        forecastRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int k = 1; k <= 2; k++) {
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            WeatherIconView fi = new WeatherIconView(this);
            fi.setCode(prefs.getInt("weatherCode" + k, 3));
            if (k == 1) forecastIcon1 = fi; else forecastIcon2 = fi;
            cell.addView(fi, new LinearLayout.LayoutParams(dp(36), dp(28)));
            TextView fl = new TextView(this);
            fl.setText("+" + k + " JAM");
            fl.setTextColor(Color.WHITE); fl.setTextSize(8);
            fl.setTypeface(android.graphics.Typeface.MONOSPACE);
            cell.addView(fl);
            forecastRow.addView(cell, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        leftBlock.addView(forecastRow);
        ScrollView infoSlide = new ScrollView(this);
        infoSlide.setVerticalScrollBarEnabled(false);
        infoSlide.setFadingEdgeLength(dp(16));
        infoSlide.setVerticalFadingEdgeEnabled(true);
        infoSlide.addView(weatherView);
        leftBlock.addView(infoSlide, new LinearLayout.LayoutParams(-1, 0, 1f));
        // Slide otomatis di dalam frame kiri saja.
        handler.postDelayed(new Runnable() {
            public void run() {
                int max = weatherView.getHeight() - infoSlide.getHeight();
                if (max > 0) {
                    int next = infoSlide.getScrollY() + dp(44);
                    infoSlide.smoothScrollTo(0, next > max ? 0 : next);
                }
                handler.postDelayed(this, 3500);
            }
        }, 3500);
        LinearLayout.LayoutParams lbp = new LinearLayout.LayoutParams(0, dp(150), 1f);
        lbp.rightMargin = dp(10);
        leftBlockRef = leftBlock;
        widget.addView(leftBlock, lbp);
        LinearLayout rightBlock = new LinearLayout(this);
        rightBlock.setOrientation(LinearLayout.VERTICAL);
        rightBlock.setGravity(Gravity.CENTER);
        rightBlock.setBackground(liquidGlass(36));
        rightBlock.setElevation(dp(3));
        rightBlock.setPadding(dp(18), dp(16), dp(18), dp(16));
        TextView bigClock = new TextView(this);
        bigClock.setText(new SimpleDateFormat("HH\nmm", Locale.ROOT).format(new Date()));
        bigClock.setTextColor(Color.WHITE); bigClock.setTextSize(30);
        bigClock.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        bigClock.setLetterSpacing(0.18f);
        bigClock.setGravity(Gravity.CENTER);
        bigClock.setShadowLayer(6f, 0f, 3f, Color.argb(120, 0, 0, 0));
        rightBlock.addView(bigClock);
        TextView dateIn = new TextView(this);
        dateIn.setText(new SimpleDateFormat("EEEE, d MMMM", new Locale("id", "ID")).format(new Date()));
        dateIn.setTextColor(Color.WHITE); dateIn.setTextSize(10);
        dateIn.setTypeface(android.graphics.Typeface.MONOSPACE);
        dateIn.setLetterSpacing(0.14f); dateIn.setAllCaps(true);
        dateIn.setGravity(Gravity.CENTER);
        rightBlock.addView(dateIn);
        rightBlockRef = rightBlock;
        widget.addView(rightBlock, new LinearLayout.LayoutParams(0, dp(150), 1f));
        fetchWeather();
        homeLayer.addView(widget, wp);
        boolean vertical = prefs.getBoolean("slideVertical", false);
        pager = new android.widget.HorizontalScrollView(this);
        pager.setHorizontalScrollBarEnabled(false);
        pager.setFadingEdgeLength(dp(20));
        pager.setHorizontalFadingEdgeEnabled(true);
        pager.setClipToPadding(true);
        pagesRow = new LinearLayout(this);
        pagesRow.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        if (!vertical) pager.addView(pagesRow,
                new android.widget.HorizontalScrollView.LayoutParams(-2, -1));
        LinearLayout.LayoutParams pagerLp = vertical
                ? new LinearLayout.LayoutParams(-1, -2)
                : new LinearLayout.LayoutParams(-1, 0, 1f);
        if (!vertical) { pagerLp.leftMargin = -dp(20); pagerLp.rightMargin = -dp(20); }
        homeLayer.addView(vertical ? (View) pagesRow : (View) pager, pagerLp);
        // Snap ke halaman terdekat setelah geser.
        final float[] downX = new float[1];
        final int[] startPage = new int[1];
        pager.setOnTouchListener((v, e) -> {
            int pageW = Math.max(1, pager.getWidth());
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                downX[0] = e.getX();
                startPage[0] = Math.round((float) pager.getScrollX() / pageW);
            } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                float dxm = e.getX() - downX[0];
                float a = Math.min(0.85f, Math.abs(dxm) / dp(140));
                edgeBlur(dxm > 0 ? a : 0f, dxm < 0 ? a : 0f, 0f, 0f);
            } else if (e.getAction() == MotionEvent.ACTION_UP
                    || e.getAction() == MotionEvent.ACTION_CANCEL) {
                edgeBlur(0f, 0f, 0f, 0f);
                float dx = e.getX() - downX[0];
                int page = startPage[0];
                // Swipe ringan saja (24dp) sudah pindah halaman.
                if (dx < -dp(24)) page++;
                else if (dx > dp(24)) page--;
                int maxPage = Math.max(0, pagesRow.getChildCount() - 1);
                page = Math.max(0, Math.min(maxPage, page));
                final int targetX = page * pageW;
                // Hentikan pantulan/fling bawaan, animasikan sendiri ke halaman tujuan.
                pager.scrollTo(pager.getScrollX(), 0);
                android.animation.ValueAnimator anim = android.animation.ValueAnimator
                        .ofInt(pager.getScrollX(), targetX);
                anim.setDuration(260);
                anim.setInterpolator(new android.view.animation.DecelerateInterpolator());
                anim.addUpdateListener(a -> pager.scrollTo((Integer) a.getAnimatedValue(), 0));
                anim.start();
            }
            return false;
        });

        dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER);
        dock.setBackground(liquidGlass(20));
        dock.setElevation(dp(3));
        dock.setOnDragListener((v, e) -> {
            if (e.getAction() == android.view.DragEvent.ACTION_DROP
                    && e.getClipData() != null && e.getClipData().getItemCount() > 0) {
                String flat = e.getClipData().getItemAt(0).getText().toString();
                for (AppInfo a : apps) {
                    if (a.component.flattenToString().equals(flat)) {
                        java.util.List<AppInfo> list = dockApps();
                        if (!list.contains(a)) {
                            list.add(a); saveDock(list); fillHome();
                            Toast.makeText(this, a.label + " masuk dock", Toast.LENGTH_SHORT).show();
                        }
                    }
                }
            }
            return true;
        });
        dock.setPadding(dp(8), dp(8), dp(8), dp(8));
        dock.setClipChildren(false); dock.setClipToPadding(false);
        android.widget.HorizontalScrollView dockScroll =
                new android.widget.HorizontalScrollView(this);
        dockScroll.setHorizontalScrollBarEnabled(false);
        dockScroll.setFillViewport(true);
        dockScroll.setClipChildren(false); dockScroll.setClipToPadding(false);
        dockRow = new LinearLayout(this);
        dockRow.setOrientation(LinearLayout.HORIZONTAL);
        dockRow.setGravity(Gravity.CENTER);
        dockRow.setClipChildren(false); dockRow.setClipToPadding(false);
        dock.setClipChildren(false); dock.setClipToPadding(false);
        dockScroll.addView(dockRow,
                new android.widget.HorizontalScrollView.LayoutParams(-2, -2));
        dock.addView(dockScroll, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(-1, -2);
        dp2.topMargin = dp(12);
        if (prefs.getBoolean("slideVertical", false)) {
            FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(-1, -2);
            dockLp.gravity = Gravity.BOTTOM;
            dockLp.leftMargin = dp(20); dockLp.rightMargin = dp(20); dockLp.bottomMargin = dp(16);
            root.addView(dock, dockLp);
        } else {
            homeLayer.addView(dock, dp2);
        }

        buildDrawer();
        fillHome();
        homeLayer.setOnLongClickListener(v -> { showSettings(); return true; });
        homeLayer.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) downY = e.getY();
            if (e.getAction() == MotionEvent.ACTION_UP && downY - e.getY() > dp(90)) toggleDrawer(true);
            return false;
        });
        setContentView(root);
        root.post(this::syncGlassRects);
        handler.postDelayed(this::syncGlassRects, 350);
        handler.postDelayed(this::syncGlassRects, 900);
        final int builtWidth = getResources().getDisplayMetrics().widthPixels;
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
            int w = r - l;
            if (w > 0 && Math.abs(w - builtWidth) > dp(120)) {
                // Lebar berubah besar (lipat/buka): susun ulang grid & dock.
                buildUi();
                maybePlayVideo(false);
            }
        });
    }

    private Bitmap iconBitmap(AppInfo a) {
        String key = a.component.flattenToString();
        Bitmap b = iconCache.get(key);
        if (b != null) return b;
        int size = dp(56);
        b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        a.icon.setBounds(0, 0, size, size);
        a.icon.draw(c);
        iconCache.put(key, b);
        return b;
    }

    private FrameLayout badgeWrap(AppInfo a, View icon) {
        FrameLayout wrap = new FrameLayout(this);
        wrap.setClipChildren(false); wrap.setClipToPadding(false);
        wrap.addView(icon, new FrameLayout.LayoutParams(-1, -1));
        Integer c = BadgeListener.COUNTS.get(a.component.getPackageName());
        if (c != null && c > 0) {
            TextView badge = new TextView(this);
            badge.setText(c > 99 ? "99+" : String.valueOf(c));
            badge.setTextColor(Color.WHITE);
            badge.setTextSize(10);
            badge.setGravity(Gravity.CENTER);
            badge.setPadding(dp(5), dp(1), dp(5), dp(1));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.rgb(255, 59, 48));
            bg.setCornerRadius(dp(10));
            badge.setBackground(bg);
            badge.setElevation(dp(12));
            badge.setMinWidth(dp(20)); badge.setMinHeight(dp(20));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-2, -2);
            blp.gravity = Gravity.TOP | Gravity.END;
            blp.topMargin = -dp(6); blp.rightMargin = -dp(6);
            wrap.addView(badge, blp);
        }
        return wrap;
    }

    private View appCell(AppInfo a, boolean withLabel) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(dp(8), dp(8), dp(8), dp(8));
        cell.setClipChildren(false); cell.setClipToPadding(false);
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(iconBitmap(a));
        iv.setElevation(dp(1));
        iv.setOutlineProvider(new android.view.ViewOutlineProvider() {
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(14));
            }
        });
        iv.setClipToOutline(true);
        int iconSize = dp(56);
        cell.addView(badgeWrap(a, iv), new LinearLayout.LayoutParams(iconSize, iconSize));
        if (withLabel && showLabels()) {
            TextView tv = new TextView(this);
            tv.setText(a.label);
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(11);
            tv.setGravity(Gravity.CENTER);
            tv.setShadowLayer(4f, 0f, 2f, Color.argb(180, 0, 0, 0));
            tv.setMaxLines(1);
            tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            cell.addView(tv, new LinearLayout.LayoutParams(-1, -2));
        }
        cell.setOnClickListener(v -> launch(a));
        cell.setOnDragListener((v, e) -> {
            if (e.getAction() == android.view.DragEvent.ACTION_DROP
                    && e.getClipData() != null && e.getClipData().getItemCount() > 0) {
                String flat = e.getClipData().getItemAt(0).getText().toString();
                if (!flat.equals(a.component.flattenToString())) {
                    for (AppInfo dragged : apps) {
                        if (dragged.component.flattenToString().equals(flat)) {
                            java.util.Map<String, java.util.List<AppInfo>> map = folders();
                            for (java.util.List<AppInfo> m : map.values()) m.remove(dragged);
                            String fname = "Folder " + (map.size() + 1);
                            java.util.List<AppInfo> members = new java.util.ArrayList<>();
                            members.add(a); members.add(dragged);
                            map.put(fname, members);
                            saveFolders(map); fillHome();
                            Toast.makeText(this, "Folder dibuat: " + fname, Toast.LENGTH_SHORT).show();
                        }
                    }
                }
            }
            return true;
        });
        cell.setOnLongClickListener(v -> {
            android.content.ClipData clip = android.content.ClipData.newPlainText(
                    "app", a.component.flattenToString());
            if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
            v.startDragAndDrop(clip, new View.DragShadowBuilder(v), null, 0);
            Toast.makeText(this, "Seret ke dock bawah atau folder", Toast.LENGTH_SHORT).show();
            return true;
        });
        return cell;
    }

    private java.util.List<AppInfo> dockApps() {
        java.util.List<AppInfo> out = new java.util.ArrayList<>();
        String saved = prefs.getString("dockApps", "");
        if (!saved.isEmpty()) {
            for (String flat : saved.split(",")) {
                for (AppInfo a : apps) {
                    if (a.component.flattenToString().equals(flat)) out.add(a);
                }
            }
        }
        if (out.isEmpty()) {
            int n = Math.min(apps.size(), innerScreen() ? 6 : 4);
            for (int i = 0; i < n; i++) out.add(apps.get(i));
        }
        return out;
    }

    private void saveDock(java.util.List<AppInfo> list) {
        StringBuilder sb = new StringBuilder();
        for (AppInfo a : list) {
            if (sb.length() > 0) sb.append(",");
            sb.append(a.component.flattenToString());
        }
        prefs.edit().putString("dockApps", sb.toString()).apply();
    }

    private View dockCell(AppInfo a) {
        FrameLayout wrap = new FrameLayout(this);
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(dp(8), dp(8), dp(8), dp(8));
        cell.setClipChildren(false); cell.setClipToPadding(false);
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(iconBitmap(a));
        iv.setElevation(dp(1));
        iv.setOutlineProvider(new android.view.ViewOutlineProvider() {
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(14));
            }
        });
        iv.setClipToOutline(true);
        int iconSize = dp(56);
        cell.addView(badgeWrap(a, iv), new LinearLayout.LayoutParams(iconSize, iconSize));
        wrap.addView(cell);
        TextView minus = new TextView(this);
        minus.setText("\u2212");
        minus.setTextColor(Color.WHITE); minus.setTextSize(14);
        minus.setGravity(Gravity.CENTER);
        GradientDrawable red = new GradientDrawable();
        red.setShape(GradientDrawable.OVAL);
        red.setColor(Color.rgb(255, 59, 48));
        minus.setBackground(red);
        minus.setVisibility(View.GONE);
        minus.setElevation(dp(8));
        FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(dp(24), dp(24));
        mlp.gravity = Gravity.TOP | Gravity.RIGHT;
        wrap.addView(minus, mlp);
        wrap.setOnDragListener((v, e) -> {
            if (e.getAction() == android.view.DragEvent.ACTION_DROP
                    && e.getClipData() != null && e.getClipData().getItemCount() > 0) {
                String flat = e.getClipData().getItemAt(0).getText().toString();
                java.util.List<AppInfo> list = dockApps();
                AppInfo dragged = null;
                for (AppInfo x : list) if (x.component.flattenToString().equals(flat)) dragged = x;
                if (dragged != null && dragged != a) {
                    list.remove(dragged);
                    list.add(list.indexOf(a), dragged);
                    saveDock(list); fillHome();
                    Toast.makeText(this, "Urutan dock diubah", Toast.LENGTH_SHORT).show();
                }
            }
            return true;
        });
        minus.setOnClickListener(v -> {
            java.util.List<AppInfo> list = dockApps();
            list.remove(a); saveDock(list); fillHome();
            Toast.makeText(this, a.label + " keluar dari dock", Toast.LENGTH_SHORT).show();
        });
        cell.setOnClickListener(v -> {
            if (minus.getVisibility() == View.VISIBLE) minus.setVisibility(View.GONE);
            else launch(a);
        });
        final Runnable showMinus = () -> minus.setVisibility(View.VISIBLE);
        cell.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) handler.postDelayed(showMinus, 4000);
            if (e.getAction() == MotionEvent.ACTION_UP
                    || e.getAction() == MotionEvent.ACTION_CANCEL) handler.removeCallbacks(showMinus);
            return false;
        });
        cell.setOnLongClickListener(v -> {
            android.content.ClipData clip = android.content.ClipData.newPlainText(
                    "dock", a.component.flattenToString());
            if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
            v.startDragAndDrop(clip, new View.DragShadowBuilder(v), null, 0);
            Toast.makeText(this, "Seret ke posisi baru di dock", Toast.LENGTH_SHORT).show();
            return true;
        });
        return wrap;
    }


    private java.util.Map<String, java.util.List<AppInfo>> folders() {
        java.util.Map<String, java.util.List<AppInfo>> out = new java.util.LinkedHashMap<>();
        String saved = prefs.getString("folders", "");
        if (saved.isEmpty()) return out;
        for (String part : saved.split(";")) {
            String[] kv = part.split("\\|", 2);
            if (kv.length < 2) continue;
            java.util.List<AppInfo> members = new java.util.ArrayList<>();
            for (String flat : kv[1].split(",")) {
                for (AppInfo a : apps) if (a.component.flattenToString().equals(flat)) members.add(a);
            }
            if (!members.isEmpty()) out.put(kv[0], members);
        }
        return out;
    }

    private void saveFolders(java.util.Map<String, java.util.List<AppInfo>> map) {
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, java.util.List<AppInfo>> e : map.entrySet()) {
            if (sb.length() > 0) sb.append(";");
            sb.append(e.getKey()).append("|");
            for (int i = 0; i < e.getValue().size(); i++) {
                if (i > 0) sb.append(",");
                sb.append(e.getValue().get(i).component.flattenToString());
            }
        }
        prefs.edit().putString("folders", sb.toString()).apply();
    }

    private java.util.List<Object> homeItems() {
        java.util.Map<String, java.util.List<AppInfo>> map = folders();
        java.util.Set<AppInfo> inFolder = new java.util.HashSet<>();
        for (java.util.List<AppInfo> m : map.values()) inFolder.addAll(m);
        java.util.List<Object> out = new java.util.ArrayList<>();
        java.util.Set<String> placed = new java.util.HashSet<>();
        for (AppInfo a : apps) {
            String fname = null;
            for (java.util.Map.Entry<String, java.util.List<AppInfo>> e : map.entrySet()) {
                if (e.getValue().contains(a)) fname = e.getKey();
            }
            if (fname != null) {
                if (!placed.contains(fname)) { out.add(fname); placed.add(fname); }
            } else out.add(a);
        }
        return out;
    }

    private View folderCell(String name, java.util.List<AppInfo> members) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(dp(6), dp(10), dp(6), dp(10));
        GridLayout frame = new GridLayout(this);
        frame.setColumnCount(2);
        frame.setBackground(liquidGlass(18));
        frame.setPadding(dp(8), dp(8), dp(8), dp(8));
        for (int i = 0; i < Math.min(4, members.size()); i++) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(iconBitmap(members.get(i)));
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = dp(20); lp.height = dp(20);
            lp.setMargins(dp(2), dp(2), dp(2), dp(2));
            frame.addView(iv, lp);
        }
        cell.addView(frame, new LinearLayout.LayoutParams(dp(56), dp(56)));
        if (showLabels()) {
            TextView tv = new TextView(this);
            tv.setText(name); tv.setTextColor(Color.WHITE); tv.setTextSize(11);
            tv.setGravity(Gravity.CENTER); tv.setMaxLines(1);
            tv.setShadowLayer(4f, 0f, 2f, Color.argb(180, 0, 0, 0));
            cell.addView(tv, new LinearLayout.LayoutParams(-1, -2));
        }
        cell.setOnClickListener(v -> showFolder(name, members));
        cell.setOnDragListener((v, e) -> {
            if (e.getAction() == android.view.DragEvent.ACTION_DROP
                    && e.getClipData() != null && e.getClipData().getItemCount() > 0) {
                String flat = e.getClipData().getItemAt(0).getText().toString();
                for (AppInfo a : apps) {
                    if (a.component.flattenToString().equals(flat) && !members.contains(a)) {
                        java.util.Map<String, java.util.List<AppInfo>> map = folders();
                        for (java.util.List<AppInfo> m : map.values()) m.remove(a);
                        map.get(name).add(a);
                        saveFolders(map); fillHome();
                        Toast.makeText(this, a.label + " masuk folder " + name, Toast.LENGTH_SHORT).show();
                    }
                }
            }
            return true;
        });
        return cell;
    }

    private void showFolder(String name, java.util.List<AppInfo> members) {
        GridLayout grid = new GridLayout(this);
            grid.setClipChildren(false); grid.setClipToPadding(false);
        grid.setColumnCount(4);
        grid.setPadding(dp(16), dp(16), dp(16), dp(16));
        int w = getResources().getDisplayMetrics().widthPixels;
        for (AppInfo a : members) {
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = (w - dp(80)) / 4; lp.height = -2;
            grid.addView(appCell(a, true), lp);
        }
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setBackground(darkGlass(20));
        scroll.addView(grid);
        TextView titleView = new TextView(this);
        titleView.setText(name);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(20);
        titleView.setPadding(dp(24), dp(20), dp(24), dp(8));
        titleView.setOnClickListener(v -> {
            android.widget.EditText input = new android.widget.EditText(this);
            input.setText(name);
            input.setSelection(name.length());
            new AlertDialog.Builder(this).setTitle("Ganti nama folder").setView(input)
                    .setPositiveButton("Simpan", (d, x) -> {
                        String newName = input.getText().toString().trim();
                        if (!newName.isEmpty() && !newName.equals(name)) {
                            java.util.Map<String, java.util.List<AppInfo>> map = folders();
                            java.util.List<AppInfo> m = map.remove(name);
                            if (m != null) { map.put(newName, m); saveFolders(map); }
                            titleView.setText(newName);
                            fillHome();
                        }
                    }).setNegativeButton("Batal", null).show();
        });
        AlertDialog folderDialog = new AlertDialog.Builder(this)
                .setCustomTitle(titleView).setView(scroll)
                .setNegativeButton("Bubarkan folder", (d, x) -> {
                    java.util.Map<String, java.util.List<AppInfo>> map = folders();
                    map.remove(name); saveFolders(map); fillHome();
                })
                .setPositiveButton("Tutup", null).create();
        folderDialog.getWindow().setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        folderDialog.getWindow().setDimAmount(0.7f);
        homeLayer.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                28f, 28f, android.graphics.Shader.TileMode.CLAMP));
        folderDialog.setOnDismissListener(d -> homeLayer.setRenderEffect(null));
        folderDialog.show();
    }

    private void fillHome() {
        pagesRow.setClipChildren(false); pagesRow.setClipToPadding(false);
        pagesRow.removeAllViews();
        if (prefs.getBoolean("slideVertical", false)) {
            GridLayout grid = new GridLayout(this);
            grid.setClipChildren(false); grid.setClipToPadding(false);
            grid.setColumnCount(columns());
            int pageW = getResources().getDisplayMetrics().widthPixels;
            for (Object item : homeItems()) {
                GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
                lp.width = (pageW - dp(40)) / columns(); lp.height = -2;
                grid.addView(item instanceof String
                        ? folderCell((String) item, folders().get(item))
                        : appCell((AppInfo) item, true), lp);
            }
            pagesRow.addView(grid, new LinearLayout.LayoutParams(-1, -2));
            dockRow.removeAllViews();
            int vis = innerScreen() ? 10 : 5;
            int cw = dp(72);
            for (AppInfo a : dockApps()) {
                dockRow.addView(dockCell(a), new LinearLayout.LayoutParams(cw, -2));
            }
            fillRecentDock();
            return;
        }
        int rows = innerScreen() ? 4 : 5;
        int perPage = columns() * rows;
        int pageW = pager != null && pager.getWidth() > 0 ? pager.getWidth() : getResources().getDisplayMetrics().widthPixels;
        java.util.List<Object> items = homeItems();
        for (int start = 0; start < items.size(); start += perPage) {
            GridLayout grid = new GridLayout(this);
            grid.setClipChildren(false); grid.setClipToPadding(false);
            grid.setColumnCount(columns());
            grid.setPadding(dp(20), 0, dp(20), 0);
            int end = Math.min(items.size(), start + perPage);
            for (int i = start; i < end; i++) {
                GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
                lp.width = (pageW - dp(40)) / columns(); lp.height = 0;
                lp.rowSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
                Object item = items.get(i);
                grid.addView(item instanceof String
                        ? folderCell((String) item, folders().get(item))
                        : appCell((AppInfo) item, true), lp);
            }
            pagesRow.addView(grid, new LinearLayout.LayoutParams(pageW, -1));
        }
        dockRow.removeAllViews();
        int vis = innerScreen() ? 10 : 5;
        int cw = dp(72);
        for (AppInfo a : dockApps()) {
            dockRow.addView(dockCell(a), new LinearLayout.LayoutParams(cw, -2));
        }
        fillRecentDock();
        // Drop ikon dari slider ke dock.
        dock.setOnDragListener((v, e) -> {
            if (e.getAction() == android.view.DragEvent.ACTION_DROP) {
                String flat = e.getClipData().getItemAt(0).getText().toString();
                for (AppInfo a : apps) {
                    if (a.component.flattenToString().equals(flat)) {
                        java.util.List<AppInfo> list = dockApps();
                        if (!list.contains(a)) { list.add(a); saveDock(list); fillHome(); }
                    }
                }
                return true;
            }
            return true;
        });
    }


    private void fillRecentDock() {
        if (!innerScreen()) return;
        String rec = prefs.getString("recentApps", "");
        if (rec.isEmpty()) return;
        View divider = new View(this);
        divider.setBackgroundColor(Color.argb(60, 255, 255, 255));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(1), dp(48));
        dlp.gravity = Gravity.CENTER_VERTICAL;
        dlp.setMargins(dp(6), 0, dp(6), 0);
        dockRow.addView(divider, dlp);
        for (String flat : rec.split(",")) {
            for (AppInfo a : apps) {
                if (a.component.flattenToString().equals(flat)) {
                    View cell = dockCell(a);
                    cell.setOnLongClickListener(v -> {
                        Intent i = new Intent(Intent.ACTION_MAIN)
                                .addCategory(Intent.CATEGORY_LAUNCHER)
                                .setComponent(a.component)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        android.app.ActivityOptions opts = android.app.ActivityOptions.makeBasic();
                        try {
                            android.app.ActivityOptions.class
                                    .getMethod("setLaunchWindowingMode", int.class)
                                    .invoke(opts, 3);
                            startActivity(i, opts.toBundle());
                        } catch (Exception e) { launch(a); }
                        return true;
                    });
                    dockRow.addView(cell, new LinearLayout.LayoutParams(dp(72), -2));
                }
            }
        }
    }

    private void buildDrawer() {
        drawerLayer = new LinearLayout(this);
        drawerLayer.setOrientation(LinearLayout.VERTICAL);
        drawerLayer.setBackgroundColor(Color.argb(235, 12, 18, 32));
        drawerLayer.setPadding(dp(20), dp(48), dp(20), dp(16));
        drawerLayer.setVisibility(View.GONE);

        EditText search = new EditText(this);
        search.setHint("Cari aplikasi");
        search.setTextColor(Color.WHITE);
        search.setHintTextColor(Color.argb(160, 255, 255, 255));
        search.setBackground(glass(24));
        search.setPadding(dp(18), dp(12), dp(18), dp(12));
        drawerLayer.addView(search);

        ScrollView scroll = new ScrollView(this);
        GridLayout grid = new GridLayout(this);
            grid.setClipChildren(false); grid.setClipToPadding(false);
        grid.setColumnCount(columns());
        scroll.addView(grid, new ScrollView.LayoutParams(-1, -2));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, 0, 1f);
        sp.topMargin = dp(16);
        drawerLayer.addView(scroll, sp);

        Runnable fill = () -> {
            grid.removeAllViews();
            grid.setColumnCount(columns());
            String q = search.getText().toString().toLowerCase(Locale.ROOT);
            for (AppInfo a : apps) {
                if (!q.isEmpty() && !a.label.toLowerCase(Locale.ROOT).contains(q)) continue;
                GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
                lp.width = 0; lp.height = -2;
                lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
                grid.addView(appCell(a, true), lp);
            }
        };
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { fill.run(); }
            public void afterTextChanged(Editable s) {}
        });
        drawerLayer.setTag(fill);
        root.addView(drawerLayer, new FrameLayout.LayoutParams(-1, -1));
    }

    private void syncGlassRects() {
        if (videoView == null || widgetPanel == null || dock == null) return;
        int W = root.getWidth(), H = root.getHeight();
        if (W == 0 || H == 0) return;
        int[] rootLoc = new int[2]; root.getLocationOnScreen(rootLoc);
        float[] lr = leftBlockRef != null ? rectOf(leftBlockRef, rootLoc, W, H)
                : rectOf(widgetPanel, rootLoc, W, H);
        float[] rr = rightBlockRef != null ? rectOf(rightBlockRef, rootLoc, W, H) : lr;
        float[] dr = rectOf(dock, rootLoc, W, H);
        videoView.setGlassRects(lr, rr, dr);
    }

    private float[] rectOf(View v, int[] rootLoc, int W, int H) {
        int[] loc = new int[2]; v.getLocationOnScreen(loc);
        float x = (float) (loc[0] - rootLoc[0]) / W;
        float top = (float) (loc[1] - rootLoc[1]) / H;
        float w = (float) v.getWidth() / W;
        float h = (float) v.getHeight() / H;
        return new float[]{x, 1f - top - h, w, h};
    }

    private void toggleDrawer(boolean open) {
        drawerOpen = open;
        drawerLayer.setVisibility(open ? View.VISIBLE : View.GONE);
        if (open) ((Runnable) drawerLayer.getTag()).run();
    }

    private void launch(AppInfo a) {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(a.component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(i);
            String rec = prefs.getString("recentApps", "");
            java.util.List<String> list = new java.util.ArrayList<>();
            list.add(a.component.flattenToString());
            for (String f : rec.split(",")) {
                if (!f.isEmpty() && !list.contains(f) && list.size() < 5) list.add(f);
            }
            prefs.edit().putString("recentApps", String.join(",", list)).apply();
        } catch (Exception e) {
            Toast.makeText(this, "Tidak bisa membuka " + a.label, Toast.LENGTH_SHORT).show();
        }
    }

    private void showAppMenu(AppInfo a) {
        new AlertDialog.Builder(this)
                .setTitle(a.label)
                .setItems(new String[]{"Info aplikasi", "Pengaturan launcher"}, (d, w) -> {
                    if (w == 0) {
                        startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + a.component.getPackageName())));
                    } else showSettings();
                }).show();
    }


    private String categoryOf(AppInfo a) {
        try {
            android.content.pm.ApplicationInfo ai = getPackageManager()
                    .getApplicationInfo(a.component.getPackageName(), 0);
            switch (ai.category) {
                case android.content.pm.ApplicationInfo.CATEGORY_GAME: return "Game";
                case android.content.pm.ApplicationInfo.CATEGORY_AUDIO: return "Musik";
                case android.content.pm.ApplicationInfo.CATEGORY_VIDEO: return "Foto & Video";
                case android.content.pm.ApplicationInfo.CATEGORY_IMAGE: return "Foto & Video";
                case android.content.pm.ApplicationInfo.CATEGORY_SOCIAL: return "Sosial";
                case android.content.pm.ApplicationInfo.CATEGORY_NEWS: return "Berita";
                case android.content.pm.ApplicationInfo.CATEGORY_MAPS: return "Peta";
                case android.content.pm.ApplicationInfo.CATEGORY_PRODUCTIVITY: return "Produktivitas";
            }
        } catch (Exception ignored) {}
        String n = (a.label + " " + a.component.getPackageName()).toLowerCase();
        if (n.contains("bank") || n.contains("wallet") || n.contains("dana")
                || n.contains("ovo") || n.contains("pay")) return "Keuangan";
        if (n.contains("chat") || n.contains("whatsapp") || n.contains("telegram")) return "Sosial";
        if (n.contains("game") || n.contains("racing")) return "Game";
        if (n.contains("music") || n.contains("spotify")) return "Musik";
        if (n.contains("camera") || n.contains("photo") || n.contains("gallery")) return "Foto & Video";
        return "Lainnya";
    }

    private void showCategoryFolderPicker() {
        java.util.Map<String, java.util.List<AppInfo>> byCat = new java.util.TreeMap<>();
        for (AppInfo a : apps) {
            byCat.computeIfAbsent(categoryOf(a), k -> new java.util.ArrayList<>()).add(a);
        }
        String[] cats = byCat.keySet().toArray(new String[0]);
        String[] labels = new String[cats.length];
        boolean[] checked = new boolean[cats.length];
        for (int i = 0; i < cats.length; i++) {
            labels[i] = cats[i] + " (" + byCat.get(cats[i]).size() + " aplikasi)";
        }
        new AlertDialog.Builder(this).setTitle("Folder dari kategori mana?")
                .setMultiChoiceItems(labels, checked, (d, w, isChecked) -> checked[w] = isChecked)
                .setPositiveButton("Buat folder", (d, x) -> {
                    java.util.Map<String, java.util.List<AppInfo>> map = folders();
                    for (int i = 0; i < cats.length; i++) {
                        if (checked[i]) map.put(cats[i], byCat.get(cats[i]));
                    }
                    saveFolders(map); fillHome();
                    Toast.makeText(this, "Folder kategori dibuat, sisa aplikasi tetap di slider",
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Batal", null).show();
    }

    private void showSettings() {
        String[] items = {
                "Aktifkan badge notifikasi",
                showLabels() ? "Sembunyikan nama aplikasi" : "Tampilkan nama aplikasi",
                "Transparansi kaca: " + glassAlpha(),
                "Pilih wallpaper video",
                "Mode wallpaper video: " + modeLabel(),
                "Hapus wallpaper video",
                "Jadikan launcher default",
                prefs.getBoolean("slideVertical", false)
                        ? "Arah slide: atas-bawah" : "Arah slide: samping",
                prefs.getBoolean("foldPortal", false)
                        ? "Transisi layar: portal ikon" : "Transisi layar: blur",
                "Buat folder dari kategori aplikasi"
        };
        android.widget.ListView listView = new android.widget.ListView(this);
        listView.setBackground(darkGlass(16));
        listView.setDivider(new android.graphics.drawable.ColorDrawable(
                Color.argb(31, 255, 255, 255)));
        listView.setDividerHeight(1);
        listView.setPadding(dp(4), dp(8), dp(4), dp(8));
        listView.setAdapter(new android.widget.ArrayAdapter<String>(this,
                android.R.layout.simple_list_item_1, items) {
            public View getView(int pos, View convert, android.view.ViewGroup parent) {
                TextView tv = (TextView) super.getView(pos, convert, parent);
                tv.setTextColor(Color.WHITE);
                tv.setTextSize(17);
                tv.setPadding(dp(16), dp(14), dp(16), dp(14));
                return tv;
            }
        });
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Pengaturan Sonny Launcher").setView(listView).create();
        listView.setOnItemClickListener((parent, view, w, id) -> {
            dialog.dismiss();
            {
                    switch (w) {
                        case 0:
                            try {
                                startActivity(new Intent(
                                    "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
                            } catch (Exception e) {
                                Toast.makeText(this, "Buka Pengaturan > Notifikasi > Akses notifikasi", Toast.LENGTH_LONG).show();
                            }
                            break;
                        case 1:
                            prefs.edit().putBoolean("labels", !showLabels()).apply();
                            buildUi(); maybePlayVideo(false);
                            break;
                        case 2: showGlassDialog(); break;
                        case 3: pickVideo(); break;
                        case 4: showModeDialog(); break;
                        case 5:
                            prefs.edit().remove("videoUri").apply();
                            stopVideo();
                            Toast.makeText(this, "Wallpaper video dihapus", Toast.LENGTH_SHORT).show();
                            break;
                        case 9: showCategoryFolderPicker(); break;
                        case 8:
                            prefs.edit().putBoolean("foldPortal",
                                    !prefs.getBoolean("foldPortal", false)).apply();
                            foldPulse();
                            break;
                        case 7:
                            prefs.edit().putBoolean("slideVertical",
                                    !prefs.getBoolean("slideVertical", false)).apply();
                            buildUi(); maybePlayVideo(false);
                            break;
                        case 6:
                            try {
                                startActivity(new Intent(android.provider.Settings.ACTION_HOME_SETTINGS));
                            } catch (Exception e) {
                                Toast.makeText(this, "Buka Pengaturan > Aplikasi > Aplikasi default > Peluncur", Toast.LENGTH_LONG).show();
                            }
                            break;
                    }
            }
        });
        dialog.getWindow().setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        dialog.getWindow().setDimAmount(0.7f);
        homeLayer.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                28f, 28f, android.graphics.Shader.TileMode.CLAMP));
        dialog.setOnDismissListener(d -> homeLayer.setRenderEffect(null));
        dialog.show();
    }

    private String modeLabel() {
        switch (prefs.getString("videoMode", "loop")) {
            case "once_open": return "Sekali putar saat buka layar";
            case "once_home": return "Sekali putar saat masuk home";
            default: return "Looping";
        }
    }

    private void showModeDialog() {
        String[] modes = {"Looping", "Sekali putar saat buka layar", "Sekali putar saat masuk home"};
        String[] values = {"loop", "once_open", "once_home"};
        new AlertDialog.Builder(this).setTitle("Mode wallpaper video")
                .setItems(modes, (d, w) -> {
                    prefs.edit().putString("videoMode", values[w]).apply();
                    playedThisHome = false;
                    maybePlayVideo(true);
                }).show();
    }

    private void showGlassDialog() {
        SeekBar seek = new SeekBar(this);
        seek.setMax(180);
        seek.setProgress(glassAlpha());
        new AlertDialog.Builder(this).setTitle("Transparansi kaca")
                .setView(seek)
                .setPositiveButton("Simpan", (d, w) -> {
                    prefs.edit().putInt("glass", seek.getProgress()).apply();
                    buildUi(); maybePlayVideo(false);
                })
                .setNegativeButton("Batal", null).show();
    }

    private void pickVideo() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.setType("video/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i, 42);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 42 && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
            prefs.edit().putString("videoUri", uri.toString()).apply();
            playedThisHome = false;
            maybePlayVideo(true);
            Toast.makeText(this, "Wallpaper video dipasang (" + modeLabel() + ")", Toast.LENGTH_SHORT).show();
        }
    }

    private void maybePlayVideo(boolean fromResume) {
        String uriStr = prefs.getString("videoUri", null);
        if (uriStr == null) { videoView.setVisibility(View.GONE); return; }
        String mode = prefs.getString("videoMode", "loop");
        if (!mode.equals("loop") && playedThisHome && fromResume && mode.equals("once_home")) return;
        videoView.setVisibility(View.VISIBLE);
        videoView.onResume();
        videoView.startVsync();
        // Minta refresh rate tinggi selama home terlihat agar LTPO tidak turun.
        try {
            android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.preferredRefreshRate = 120f;
            getWindow().setAttributes(lp);
        } catch (Exception ignored) {}
        videoView.setReadyListener(st -> startPlayer(Uri.parse(uriStr), mode, st));
        videoView.requestRender();
    }

    private void startPlayer(Uri uri, String mode, SurfaceTexture st) {
        try {
            stopPlayerOnly();
            player = new MediaPlayer();
            player.setDataSource(this, uri);
            player.setSurface(new Surface(st));
            player.setLooping(mode.equals("loop"));
            player.setVolume(0f, 0f);
            player.setOnPreparedListener(mp -> {
                videoView.setVideoSize(mp.getVideoWidth(), mp.getVideoHeight());
                mp.start(); playedThisHome = true;
            });
            player.setOnCompletionListener(mp -> {
                if (!mode.equals("loop")) {
                    // Berhenti di frame terakhir sebagai gambar diam.
                    try { mp.pause(); } catch (Exception ignored) {}
                }
            });
            player.prepareAsync();
        } catch (Exception e) {
            Toast.makeText(this, "Wallpaper video tidak bisa diputar", Toast.LENGTH_SHORT).show();
            videoView.setVisibility(View.GONE);
        }
    }

    private void pauseVideo() {
        if (videoView != null) { videoView.stopVsync(); videoView.onPause(); }
        try { if (player != null && player.isPlaying()) player.pause(); } catch (Exception ignored) {}
    }

    private void stopPlayerOnly() {
        try { if (player != null) { player.release(); player = null; } } catch (Exception ignored) {}
    }

    private void stopVideo() {
        stopPlayerOnly();
        if (videoView != null) videoView.setVisibility(View.GONE);
    }

    private void startClock() {
        Runnable tick = new Runnable() {
            public void run() {
                clockView.setText(new SimpleDateFormat("HH.mm", Locale.ROOT).format(new Date()));
                handler.postDelayed(this, 20000);
            }
        };
        tick.run();
    }
}
