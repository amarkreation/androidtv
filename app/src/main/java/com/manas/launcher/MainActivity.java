package com.manas.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import android.app.usage.NetworkStats;
import android.app.usage.NetworkStatsManager;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.TrafficStats;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import org.json.JSONObject;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Calendar;
import java.util.Locale;
import java.util.Scanner;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {

    // ===== Customize here =====
    private static final String DEFAULT_NAME = "Manas";
    private static final int COLUMNS = 5;
    private static final String[] THEME_NAMES = {"Midnight", "Ocean", "Forest", "Sunset", "Pure black"};
    private static final int[][] THEMES = {   // top colour, bottom colour, accent
            {0xFF101828, 0xFF1D2939, 0xFF4FC3F7},
            {0xFF04293A, 0xFF065A73, 0xFF5EEAD4},
            {0xFF0B1F17, 0xFF14452F, 0xFF86EFAC},
            {0xFF2B1038, 0xFF7A2E3A, 0xFFFFB454},
            {0xFF000000, 0xFF000000, 0xFFFFFFFF},
    };

    private static class App {
        String id, label;
        Drawable art;
        boolean banner;
        Intent intent;
    }

    private SharedPreferences prefs;
    private TextView greeting, clock;
    private String focusedKey;
    private View restore;
    private TextView weatherBig, weatherInfo, aqiBig, aqiInfo, netBig, netInfo;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private JSONObject weather, air;
    private String weatherNote = "Loading...";
    private long fetchedAt, lastBytes, lastTime, speed;
    private int generation;   // drops replies for a city that has since changed

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long bytes = TrafficStats.getTotalRxBytes(), now = SystemClock.elapsedRealtime();
            if (lastTime > 0 && now > lastTime) speed = Math.max(0, bytes - lastBytes) * 1000 / (now - lastTime);
            lastBytes = bytes;
            lastTime = now;
            showNetwork();
            if (now - fetchedAt > 30 * 60 * 1000L) fetchWeather();
            handler.postDelayed(this, 2000);
        }
    };

    private final BroadcastReceiver ticker = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { updateHeader(); }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("launcher", MODE_PRIVATE);
    }

    @Override protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(ticker, f);
        render();   // also picks up newly installed or removed apps
        lastTime = 0;
        handler.post(tick);
    }

    @Override protected void onPause() {
        super.onPause();
        unregisterReceiver(ticker);
        handler.removeCallbacks(tick);
    }

    @Override public void onBackPressed() { /* stay on the home screen */ }

    private int[] theme() {
        return THEMES[prefs.getInt("theme", 0) % THEMES.length];
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private Set<String> saved(String key) {
        return new HashSet<>(prefs.getStringSet(key, new HashSet<String>()));
    }

    private void toggle(String key, String id) {
        Set<String> s = saved(key);
        if (!s.remove(id)) s.add(id);
        prefs.edit().putStringSet(key, s).apply();
        render();
    }

    private List<App> loadApps() {
        PackageManager pm = getPackageManager();
        Map<String, App> found = new LinkedHashMap<>();
        // TV entries first so they win over the phone-style entry of the same app
        for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            Intent query = new Intent(Intent.ACTION_MAIN).addCategory(category);
            for (ResolveInfo r : pm.queryIntentActivities(query, 0)) {
                ActivityInfo a = r.activityInfo;
                if (a.packageName.equals(getPackageName()) || found.containsKey(a.packageName)) continue;
                App app = new App();
                app.id = a.packageName;
                app.label = r.loadLabel(pm).toString();
                app.art = a.loadBanner(pm);
                if (app.art == null) app.art = a.applicationInfo.loadBanner(pm);
                app.banner = app.art != null;
                if (!app.banner) app.art = r.loadIcon(pm);
                app.intent = new Intent(Intent.ACTION_MAIN).addCategory(category)
                        .setComponent(new ComponentName(a.packageName, a.name))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                found.put(app.id, app);
            }
        }
        List<App> list = new ArrayList<>(found.values());
        Collections.sort(list, (x, y) -> x.label.compareToIgnoreCase(y.label));
        return list;
    }

    private void render() {
        restore = null;
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(40), dp(27), dp(40), dp(27));   // TV overscan safe area
        page.setClipChildren(false);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        greeting = text("", 30, Color.WHITE);
        greeting.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        header.addView(greeting, new LinearLayout.LayoutParams(0, -2, 1));
        clock = text("", 18, 0xCCFFFFFF);
        clock.setGravity(Gravity.END);
        header.addView(clock);
        page.addView(header);
        updateHeader();

        LinearLayout widgets = new LinearLayout(this);
        widgets.setPadding(0, dp(14), 0, dp(4));
        widgets.setClipChildren(false);
        TextView[] w = widget(widgets, "WEATHER", v -> askCity());
        weatherBig = w[0]; weatherInfo = w[1];
        w = widget(widgets, "AIR QUALITY (US AQI)", v -> { fetchedAt = 0; fetchWeather(); });
        aqiBig = w[0]; aqiInfo = w[1];
        w = widget(widgets, "NETWORK", v -> usageAccess());
        netBig = w[0]; netInfo = w[1];
        page.addView(widgets);
        showWeather();
        showNetwork();

        LinearLayout actions = new LinearLayout(this);
        actions.setPadding(0, dp(12), 0, 0);
        actions.addView(button("Personalize", v -> personalize()));
        actions.addView(button("Android settings", v -> open(new Intent(Settings.ACTION_SETTINGS))));
        actions.addView(button("Wi-Fi", v -> open(new Intent(Settings.ACTION_WIFI_SETTINGS))));
        page.addView(actions);

        Set<String> favIds = saved("favorites"), hidden = saved("hidden");
        List<App> favorites = new ArrayList<>(), others = new ArrayList<>();
        for (App a : loadApps()) {
            if (hidden.contains(a.id)) continue;
            (favIds.contains(a.id) ? favorites : others).add(a);
        }
        if (!favorites.isEmpty()) section(page, "Manas's favourites", "fav", favorites);
        section(page, favorites.isEmpty() ? "Apps  (hold OK to pin a favourite)" : "All apps", "all", others);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{theme()[0], theme()[1]}));
        scroll.addView(page);
        setContentView(scroll);

        if (restore == null) restore = actions.getChildAt(0);
        final View target = restore;
        target.post(target::requestFocus);
    }

    private void updateHeader() {
        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        String hello = hour >= 5 && hour < 12 ? "Good morning"
                : hour >= 12 && hour < 17 ? "Good afternoon"
                : hour >= 17 && hour < 22 ? "Good evening" : "Good night";
        greeting.setText(hello + ", " + prefs.getString("name", DEFAULT_NAME));
        Date now = new Date();
        clock.setText(DateFormat.getTimeFormat(this).format(now) + "\n"
                + DateFormat.format("EEEE, d MMMM", now));
    }

    private void section(LinearLayout page, String title, String prefix, List<App> apps) {
        TextView t = text(title, 18, theme()[2]);
        t.setPadding(0, dp(20), 0, dp(6));
        page.addView(t);
        LinearLayout row = null;
        for (int i = 0; i < apps.size(); i++) {
            if (i % COLUMNS == 0) {
                row = new LinearLayout(this);
                row.setClipChildren(false);
                row.setWeightSum(COLUMNS);
                page.addView(row);
            }
            App app = apps.get(i);
            View card = card(app);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(104), 1);
            p.setMargins(dp(6), dp(6), dp(6), dp(6));
            row.addView(card, p);
            String key = prefix + ":" + app.id;
            if (key.equals(focusedKey)) restore = card;
            card.setTag(key);
        }
    }

    private View card(final App app) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(8), dp(8), dp(8), dp(8));
        box.setFocusable(true);
        box.setClickable(true);
        box.setBackground(shape(false));

        ImageView image = new ImageView(this);
        image.setImageDrawable(app.art);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        box.addView(image, new LinearLayout.LayoutParams(-1, 0, 1));
        if (!app.banner) {
            TextView name = text(app.label, 13, Color.WHITE);
            name.setGravity(Gravity.CENTER);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            box.addView(name, new LinearLayout.LayoutParams(-1, -2));
        }
        box.setContentDescription(app.label);
        box.setOnClickListener(v -> open(app.intent));
        box.setOnLongClickListener(v -> { appMenu(app); return true; });
        box.setOnFocusChangeListener((v, has) -> {
            if (has) focusedKey = (String) v.getTag();
            highlight(v, has);
        });
        return box;
    }

    private Button button(String label, View.OnClickListener action) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setBackground(shape(false));
        b.setPadding(dp(18), 0, dp(18), 0);
        b.setOnClickListener(action);
        b.setOnFocusChangeListener((v, has) -> highlight(v, has));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(42));
        p.setMargins(0, 0, dp(12), 0);
        b.setLayoutParams(p);
        return b;
    }

    private void highlight(View v, boolean has) {
        v.setBackground(shape(has));
        v.animate().scaleX(has ? 1.08f : 1f).scaleY(has ? 1.08f : 1f).setDuration(120).start();
    }

    private GradientDrawable shape(boolean focused) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(12));
        g.setColor(focused ? 0x40FFFFFF : 0x1AFFFFFF);
        if (focused) g.setStroke(dp(3), theme()[2]);
        return g;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private void open(Intent i) {
        try {
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "Can't open this on your box", Toast.LENGTH_SHORT).show();
        }
    }

    private void appMenu(App app) {
        String[] items = {
                saved("favorites").contains(app.id) ? "Remove from favourites" : "Add to favourites",
                "Hide", "App info / uninstall"};
        new AlertDialog.Builder(this).setTitle(app.label).setItems(items, (d, which) -> {
            if (which == 0) toggle("favorites", app.id);
            else if (which == 1) toggle("hidden", app.id);
            else open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + app.id)));
        }).show();
    }

    private void personalize() {
        String[] items = {"Change my name", "Choose theme", "Show hidden apps", "Set weather city"};
        new AlertDialog.Builder(this).setTitle("Personalize").setItems(items, (d, which) -> {
            if (which == 0) {
                EditText input = new EditText(this);
                input.setSingleLine(true);
                input.setText(prefs.getString("name", DEFAULT_NAME));
                new AlertDialog.Builder(this).setTitle("Your name").setView(input)
                        .setPositiveButton("Save", (x, y) -> {
                            String n = input.getText().toString().trim();
                            prefs.edit().putString("name", n.isEmpty() ? DEFAULT_NAME : n).apply();
                            render();
                        }).setNegativeButton("Cancel", null).show();
            } else if (which == 1) {
                new AlertDialog.Builder(this).setTitle("Theme").setItems(THEME_NAMES, (x, i) -> {
                    prefs.edit().putInt("theme", i).apply();
                    render();
                }).show();
            } else if (which == 3) {
                askCity();
            } else {
                prefs.edit().remove("hidden").apply();
                render();
            }
        }).show();
    }

    // ===== Widgets =====

    private TextView[] widget(LinearLayout row, String title, View.OnClickListener action) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(12));
        box.setFocusable(true);
        box.setClickable(true);
        box.setBackground(shape(false));
        box.setOnClickListener(action);
        box.setOnFocusChangeListener((v, has) -> highlight(v, has));
        box.addView(text(title, 11, theme()[2]));
        TextView big = text("", 30, Color.WHITE);
        big.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        big.setSingleLine(true);
        TextView info = text("", 12, 0xCCFFFFFF);
        info.setLines(3);
        box.addView(big);
        box.addView(info);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.setMargins(dp(6), 0, dp(6), 0);
        row.addView(box, p);
        return new TextView[]{big, info};
    }

    private void showWeather() {
        weatherBig.setText("--");
        aqiBig.setText("--");
        aqiBig.setTextColor(Color.WHITE);
        if (!prefs.contains("city")) {
            weatherInfo.setText("Press OK to set your city");
            aqiInfo.setText("Needs a city");
            return;
        }
        String city = prefs.getString("city", "");
        weatherInfo.setText(city + "\n" + weatherNote);
        aqiInfo.setText(weatherNote);
        try {
            if (weather != null) {
                JSONObject c = weather.getJSONObject("current"), d = weather.getJSONObject("daily");
                weatherBig.setText(Math.round(c.getDouble("temperature_2m")) + "\u00B0C");
                weatherInfo.setText(city + " \u00B7 " + sky(c.getInt("weather_code"))
                        + "\nFeels " + Math.round(c.getDouble("apparent_temperature")) + "\u00B0 \u00B7 Humidity "
                        + c.getInt("relative_humidity_2m") + "%"
                        + "\nHigh " + Math.round(d.getJSONArray("temperature_2m_max").getDouble(0))
                        + "\u00B0  Low " + Math.round(d.getJSONArray("temperature_2m_min").getDouble(0)) + "\u00B0");
            }
            if (air != null) {
                JSONObject c = air.getJSONObject("current");
                int aqi = (int) Math.round(c.getDouble("us_aqi"));
                int level = aqi <= 50 ? 0 : aqi <= 100 ? 1 : aqi <= 150 ? 2 : aqi <= 200 ? 3 : aqi <= 300 ? 4 : 5;
                String[] names = {"Good", "Moderate", "Unhealthy for sensitive groups", "Unhealthy",
                        "Very unhealthy", "Hazardous"};
                int[] colours = {0xFF4ADE80, 0xFFFACC15, 0xFFFB923C, 0xFFF87171, 0xFFC084FC, 0xFFFB7185};
                aqiBig.setText(String.valueOf(aqi));
                aqiBig.setTextColor(colours[level]);
                aqiInfo.setText(names[level] + "\nPM2.5  " + Math.round(c.getDouble("pm2_5"))
                        + " \u00B5g/m\u00B3\nPM10  " + Math.round(c.getDouble("pm10")) + " \u00B5g/m\u00B3");
            }
        } catch (Exception e) {
            weatherInfo.setText(city + "\nNo data right now");
        }
    }

    private String sky(int code) {
        if (code == 0) return "Clear";
        if (code <= 3) return "Cloudy";
        if (code <= 48) return "Fog";
        if (code <= 67) return "Rain";
        if (code <= 77) return "Snow";
        if (code <= 82) return "Showers";
        if (code <= 86) return "Snow showers";
        return "Thunderstorm";
    }

    private JSONObject get(String address) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(10000);
        try (InputStream in = c.getInputStream()) {
            return new JSONObject(new Scanner(in, "UTF-8").useDelimiter("\\A").next());
        } finally {
            c.disconnect();
        }
    }

    private void fetchWeather() {
        fetchedAt = SystemClock.elapsedRealtime();
        if (!prefs.contains("city")) return;
        final String where = "latitude=" + prefs.getString("lat", "") + "&longitude=" + prefs.getString("lon", "");
        final int mine = ++generation;
        new Thread(() -> {
            JSONObject w = null, a = null;
            try {
                w = get("https://api.open-meteo.com/v1/forecast?" + where
                        + "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code"
                        + "&daily=temperature_2m_max,temperature_2m_min&timezone=auto");
            } catch (Exception ignored) { }
            try {
                a = get("https://air-quality-api.open-meteo.com/v1/air-quality?" + where
                        + "&current=us_aqi,pm2_5,pm10");
            } catch (Exception ignored) { }
            final JSONObject newWeather = w, newAir = a;
            handler.post(() -> {
                if (mine != generation) return;
                if (newWeather != null) weather = newWeather;
                if (newAir != null) air = newAir;
                weatherNote = newWeather == null || newAir == null ? "Offline. Retrying later" : "";
                showWeather();
            });
        }).start();
    }

    private void askCity() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(prefs.getString("city", ""));
        new AlertDialog.Builder(this).setTitle("Your city").setView(input)
                .setPositiveButton("Save", (d, i) -> findCity(input.getText().toString().trim()))
                .setNegativeButton("Cancel", null).show();
    }

    private void findCity(String name) {
        if (name.isEmpty()) return;
        new Thread(() -> {
            try {
                JSONObject r = get("https://geocoding-api.open-meteo.com/v1/search?count=1&name="
                        + URLEncoder.encode(name, "UTF-8")).getJSONArray("results").getJSONObject(0);
                prefs.edit().putString("city", r.getString("name"))
                        .putString("lat", r.getString("latitude"))
                        .putString("lon", r.getString("longitude")).apply();
                handler.post(() -> {
                    weather = null;
                    air = null;
                    weatherNote = "Loading...";
                    showWeather();
                    fetchWeather();
                });
            } catch (Exception e) {
                handler.post(() -> Toast.makeText(this, "City not found or no internet", Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    /** Wi-Fi bytes since midnight, or -1 if usage access has not been granted. */
    private long wifiToday() {
        if (Build.VERSION.SDK_INT < 23) return -1;
        try {
            Calendar midnight = Calendar.getInstance();
            midnight.set(Calendar.HOUR_OF_DAY, 0);
            midnight.set(Calendar.MINUTE, 0);
            midnight.set(Calendar.SECOND, 0);
            NetworkStatsManager m = (NetworkStatsManager) getSystemService(Context.NETWORK_STATS_SERVICE);
            NetworkStats.Bucket b = m.querySummaryForDevice(ConnectivityManager.TYPE_WIFI, null,
                    midnight.getTimeInMillis(), System.currentTimeMillis());
            return b.getRxBytes() + b.getTxBytes();
        } catch (Exception e) {
            return -1;
        }
    }

    private String size(long bytes) {
        if (bytes >= 1L << 30) return String.format(Locale.US, "%.2f GB", bytes / (double) (1L << 30));
        if (bytes >= 1L << 20) return String.format(Locale.US, "%.1f MB", bytes / (double) (1L << 20));
        return bytes / 1024 + " KB";
    }

    private void showNetwork() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo n = cm.getActiveNetworkInfo();
        String link = "Not connected";
        if (n != null && n.isConnected()) {
            link = n.getTypeName();
            if (n.getType() == ConnectivityManager.TYPE_WIFI) {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                link = "Wi-Fi \u00B7 signal "
                        + (WifiManager.calculateSignalLevel(wm.getConnectionInfo().getRssi(), 101)) + "%";
            }
        }
        long today = wifiToday();
        netBig.setText(size(speed) + "/s");
        netInfo.setText(link + "\n" + (today >= 0
                ? "Wi-Fi today: " + size(today)
                : "All data since restart: " + size(TrafficStats.getTotalRxBytes() + TrafficStats.getTotalTxBytes()))
                + (today >= 0 ? "" : "\nPress OK for daily Wi-Fi usage"));
    }

    private void usageAccess() {
        open(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
    }
}
