package com.aboadam.downloader;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Extracts all public MP4 renditions advertised by X's syndication response. */
public final class XMediaSyndicationExtractor {
    public static final class Variant {
        public final String url;
        public final long bitrate;
        public final String label;
        Variant(String url, long bitrate) {
            this.url = url;
            this.bitrate = bitrate;
            this.label = bitrate > 0
                    ? String.format(java.util.Locale.US, "%.1f Mbps", bitrate / 1000000.0)
                    : "جودة X";
        }
    }

    public interface Callback {
        void onResult(List<Variant> variants, String error);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(9, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .build();

    private XMediaSyndicationExtractor() {}

    public static void extract(String postUrl, Callback callback) {
        if (callback == null) return;
        final String postId;
        try {
            String path = Uri.parse(postUrl).getPath();
            Matcher matcher = Pattern.compile("/status/(\\d+)").matcher(path == null ? "" : path);
            if (!matcher.find()) {
                deliver(callback, new ArrayList<>(), "رابط منشور X غير صالح");
                return;
            }
            postId = matcher.group(1);
        } catch (Exception error) {
            deliver(callback, new ArrayList<>(), "تعذر قراءة رقم منشور X");
            return;
        }

        final String token;
        try {
            double value = (Double.parseDouble(postId) / 1.0e15d) * Math.PI;
            BigDecimal number = BigDecimal.valueOf(value).stripTrailingZeros();
            BigDecimal integerPart = number.setScale(0, RoundingMode.DOWN);
            StringBuilder encoded = new StringBuilder(integerPart.toBigInteger().toString(36));
            BigDecimal fraction = number.subtract(integerPart).abs();
            if (fraction.signum() != 0) {
                encoded.append('.');
                for (int i = 0; i < 24 && fraction.signum() != 0; i++) {
                    fraction = fraction.multiply(BigDecimal.valueOf(36));
                    int digit = fraction.intValue();
                    encoded.append(Character.forDigit(digit, 36));
                    fraction = fraction.subtract(BigDecimal.valueOf(digit));
                }
            }
            token = encoded.toString().replace("0", "").replace(".", "");
        } catch (Exception error) {
            deliver(callback, new ArrayList<>(), "تعذر تجهيز طلب X");
            return;
        }

        String endpoint = "https://cdn.syndication.twimg.com/tweet-result?id="
                + postId + "&token=" + Uri.encode(token);
        Request request = new Request.Builder().url(endpoint)
                .header("User-Agent", "Googlebot")
                .header("Accept", "application/json,text/plain,*/*")
                .header("Referer", "https://platform.twitter.com/")
                .get().build();

        CLIENT.newCall(request).enqueue(new Callback() {
            @Override public void onFailure(Call call, java.io.IOException error) {
                deliver(callback, new ArrayList<>(), "فشل اتصال استخراج X");
            }

            @Override public void onResponse(Call call, Response response) {
                List<Variant> variants = new ArrayList<>();
                String errorMessage = null;
                try (Response closeable = response) {
                    if (!closeable.isSuccessful() || closeable.body() == null) {
                        errorMessage = "استجابة X غير متاحة";
                    } else {
                        String json = closeable.body().string();
                        if (json == null || json.length() > 2 * 1024 * 1024) {
                            errorMessage = "بيانات X أكبر من الحد المسموح";
                        } else {
                            JSONObject root = new JSONObject(json);
                            JSONArray mediaLists = new JSONArray();
                            JSONArray direct = root.optJSONArray("mediaDetails");
                            if (direct != null) mediaLists.put(direct);
                            JSONObject quoted = root.optJSONObject("quoted_tweet");
                            if (quoted != null && quoted.optJSONArray("mediaDetails") != null) {
                                mediaLists.put(quoted.optJSONArray("mediaDetails"));
                            }

                            Map<String, Variant> unique = new LinkedHashMap<>();
                            for (int listIndex = 0; listIndex < mediaLists.length(); listIndex++) {
                                JSONArray media = mediaLists.optJSONArray(listIndex);
                                if (media == null) continue;
                                for (int i = 0; i < media.length(); i++) {
                                    JSONObject item = media.optJSONObject(i);
                                    JSONObject info = item == null ? null : item.optJSONObject("video_info");
                                    JSONArray choices = info == null ? null : info.optJSONArray("variants");
                                    if (choices == null) continue;
                                    for (int j = 0; j < choices.length(); j++) {
                                        JSONObject choice = choices.optJSONObject(j);
                                        if (choice == null || !"video/mp4".equalsIgnoreCase(
                                                choice.optString("content_type", ""))) continue;
                                        String candidate = choice.optString("url", "").trim()
                                                .replace("\\/", "/").replace("&amp;", "&");
                                        Uri uri = Uri.parse(candidate);
                                        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(java.util.Locale.ROOT);
                                        if (!"https".equalsIgnoreCase(uri.getScheme())
                                                || !(host.equals("video.twimg.com") || host.endsWith(".video.twimg.com"))) continue;
                                        long bitrate = choice.optLong("bitrate", 0L);
                                        if (!unique.containsKey(candidate)) unique.put(candidate, new Variant(candidate, bitrate));
                                    }
                                }
                            }
                            variants.addAll(unique.values());
                            variants.sort(Comparator.comparingLong((Variant v) -> v.bitrate).reversed());
                            if (variants.size() > 12) variants = new ArrayList<>(variants.subList(0, 12));
                            if (variants.isEmpty()) errorMessage = "لم يعرض X روابط MP4 عامة لهذا المنشور";
                        }
                    }
                } catch (Exception error) {
                    errorMessage = "تعذر تحليل استجابة X";
                    variants.clear();
                }
                deliver(callback, variants, errorMessage);
            }
        });
    }

    private static void deliver(Callback callback, List<Variant> variants, String error) {
        MAIN.post(() -> callback.onResult(variants, error));
    }
}
