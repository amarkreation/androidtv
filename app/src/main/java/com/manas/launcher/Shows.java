package com.manas.launcher;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Scanner;
import java.util.Set;

/** Show catalogue from TVmaze (CC BY-SA) and on-device ranking by taste. */
class Shows {

    static final String[] GENRES = {"Action", "Adventure", "Anime", "Comedy", "Crime", "Drama",
            "Family", "Fantasy", "Horror", "Mystery", "Romance", "Science-Fiction", "Thriller"};

    static class Show {
        int id, weight;
        double rating;
        String name, poster, summary, year, where;
        List<String> genres = new ArrayList<>();
        boolean today;

        JSONObject toJson() throws Exception {
            return new JSONObject().put("id", id).put("weight", weight).put("rating", rating)
                    .put("name", name).put("poster", poster).put("summary", summary)
                    .put("year", year).put("where", where).put("today", today)
                    .put("genres", new JSONArray(genres));
        }

        static Show fromJson(JSONObject o) throws Exception {
            Show s = new Show();
            s.id = o.getInt("id");
            s.weight = o.optInt("weight");
            s.rating = o.optDouble("rating", 0);
            s.name = o.getString("name");
            s.poster = o.optString("poster");
            s.summary = o.optString("summary");
            s.year = o.optString("year");
            s.where = o.optString("where");
            s.today = o.optBoolean("today");
            JSONArray g = o.optJSONArray("genres");
            for (int i = 0; g != null && i < g.length(); i++) s.genres.add(g.getString(i));
            return s;
        }

        String meta() {
            StringBuilder b = new StringBuilder();
            if (rating > 0) b.append("\u2605 ").append(rating).append("   ");
            b.append(year);
            if (!where.isEmpty()) b.append("   ").append(where);
            if (!genres.isEmpty()) b.append("   ").append(android.text.TextUtils.join(" \u00B7 ", genres));
            return b.toString();
        }
    }

    static String download(String address) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        try (InputStream in = c.getInputStream()) {
            return new Scanner(in, "UTF-8").useDelimiter("\\A").next();
        } finally {
            c.disconnect();
        }
    }

    private static Show parse(JSONObject o) throws Exception {
        JSONObject image = o.optJSONObject("image");
        if (image == null) return null;
        Show s = new Show();
        s.id = o.getInt("id");
        s.name = o.getString("name");
        s.weight = o.optInt("weight");
        JSONObject r = o.optJSONObject("rating");
        s.rating = r == null || r.isNull("average") ? 0 : r.optDouble("average", 0);
        s.poster = image.optString("medium");
        s.summary = o.isNull("summary") ? "" : o.optString("summary").replaceAll("<[^>]*>", "")
                .replace("&amp;", "&").trim();
        String premiered = o.isNull("premiered") ? "" : o.optString("premiered");
        s.year = premiered.length() >= 4 ? premiered.substring(0, 4) : "";
        JSONObject channel = o.optJSONObject("webChannel");
        if (channel == null) channel = o.optJSONObject("network");
        s.where = channel == null ? "" : channel.optString("name");
        JSONArray g = o.optJSONArray("genres");
        for (int i = 0; g != null && i < g.length(); i++) s.genres.add(g.getString(i));
        return s;
    }

    /** Network call: run off the main thread. */
    static List<Show> fetch() {
        Map<Integer, Show> all = new LinkedHashMap<>();
        for (int page = 0; page < 3; page++) {
            try {
                JSONArray a = new JSONArray(download("https://api.tvmaze.com/shows?page=" + page));
                for (int i = 0; i < a.length(); i++) {
                    Show s = parse(a.getJSONObject(i));
                    if (s != null && s.rating >= 7.5) all.put(s.id, s);
                }
            } catch (Exception ignored) { }
        }
        try {
            String date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
            JSONArray a = new JSONArray(download("https://api.tvmaze.com/schedule/web?date=" + date));
            for (int i = 0; i < a.length(); i++) {
                JSONObject e = a.getJSONObject(i).optJSONObject("_embedded");
                if (e == null) continue;
                Show s = parse(e.getJSONObject("show"));
                if (s == null || s.weight < 60) continue;
                s.today = true;
                all.put(s.id, s);
            }
        } catch (Exception ignored) { }
        return new ArrayList<>(all.values());
    }

    /** Wide artwork for the banner, or null if the show has none. */
    static String backdrop(int id) {
        try {
            JSONArray a = new JSONArray(download("https://api.tvmaze.com/shows/" + id + "/images"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                if ("background".equals(o.optString("type"))) {
                    return o.getJSONObject("resolutions").getJSONObject("original").getString("url");
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    static void save(File file, List<Show> shows) {
        try (FileOutputStream out = new FileOutputStream(file)) {
            JSONArray a = new JSONArray();
            for (Show s : shows) a.put(s.toJson());
            out.write(a.toString().getBytes("UTF-8"));
        } catch (Exception ignored) { }
    }

    static List<Show> load(File file) {
        List<Show> list = new ArrayList<>();
        try (InputStream in = new FileInputStream(file)) {
            JSONArray a = new JSONArray(new Scanner(in, "UTF-8").useDelimiter("\\A").next());
            for (int i = 0; i < a.length(); i++) list.add(Show.fromJson(a.getJSONObject(i)));
        } catch (Exception ignored) { }
        return list;
    }

    /** Chosen genres count most, then genres of shows you saved or opened, then quality. */
    static List<Show> pick(List<Show> all, SharedPreferences prefs) {
        Set<String> chosen = prefs.getStringSet("genres", new HashSet<String>());
        Set<String> hidden = prefs.getStringSet("notInterested", new HashSet<String>());
        final Map<Show, Double> score = new java.util.HashMap<>();
        List<Show> list = new ArrayList<>();
        for (Show s : all) {
            if (hidden.contains(String.valueOf(s.id))) continue;
            double points = s.rating + s.weight / 100.0;
            for (String g : s.genres) {
                if (chosen.contains(g)) points += 2;
                points += Math.min(prefs.getInt("taste_" + g, 0), 10) * 0.2;
            }
            score.put(s, points);
            list.add(s);
        }
        Collections.sort(list, (a, b) -> Double.compare(score.get(b), score.get(a)));
        return list;
    }

    static void learn(SharedPreferences prefs, Show s, int amount) {
        SharedPreferences.Editor e = prefs.edit();
        for (String g : s.genres) e.putInt("taste_" + g, prefs.getInt("taste_" + g, 0) + amount);
        e.apply();
    }
}
