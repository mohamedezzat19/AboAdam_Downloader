package com.aboadam.downloader;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.RequestBody;

/** Extracts YouTube's real progressive video and audio URLs using the same NewPipe engine as Cast. */
public final class YoutubePageQualityExtractor {
    private static final String TAG="AboAdamYouTube";
    private static final String USER_AGENT="Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0";
    private static final ExecutorService WORKERS=Executors.newFixedThreadPool(2);
    private static final OkHttpClient HTTP=new OkHttpClient.Builder()
            .followRedirects(true).followSslRedirects(true)
            .connectTimeout(15,TimeUnit.SECONDS).readTimeout(25,TimeUnit.SECONDS)
            .callTimeout(45,TimeUnit.SECONDS).build();
    private static volatile boolean initialized;
    private static volatile String activeUserAgent=USER_AGENT;
    private static volatile String activeCookie="";

    public static final class Variant {
        public final String url,label;
        Variant(String url,String label){this.url=url;this.label=label;}
    }
    public interface Callback {
        void onResult(List<Variant> videos,List<Variant> audios,String title,String error);
    }
    private YoutubePageQualityExtractor(){}

    public static String streamUserAgent(){return activeUserAgent;}

    private static synchronized void initialize(){
        if(initialized)return;
        NewPipe.init(new Downloader(){
            @Override public org.schabi.newpipe.extractor.downloader.Response execute(Request request)
                    throws IOException, ReCaptchaException {
                okhttp3.Request.Builder builder=new okhttp3.Request.Builder().url(request.url());
                boolean hasAgent=false;
                for(Map.Entry<String,List<String>> entry:request.headers().entrySet()){
                    if(entry.getKey()==null||entry.getValue()==null)continue;
                    if("user-agent".equalsIgnoreCase(entry.getKey())&&!entry.getValue().isEmpty()){
                        String candidate=entry.getValue().get(0);
                        if(candidate!=null&&!candidate.trim().isEmpty())activeUserAgent=candidate.trim();
                        hasAgent=true;
                    }
                    for(String value:entry.getValue())if(value!=null)builder.addHeader(entry.getKey(),value);
                }
                if(!hasAgent)builder.header("User-Agent",USER_AGENT);
                String host=Uri.parse(request.url()).getHost();
                if(!activeCookie.isEmpty()&&host!=null&&(host.equalsIgnoreCase("youtube.com")
                        ||host.endsWith(".youtube.com")||host.endsWith(".googlevideo.com")))
                    builder.header("Cookie",activeCookie);
                String method=request.httpMethod();
                if("POST".equalsIgnoreCase(method)){
                    byte[] data=request.dataToSend();
                    builder.post(RequestBody.create(data==null?new byte[0]:data,MediaType.parse("application/octet-stream")));
                }else if("HEAD".equalsIgnoreCase(method))builder.head();
                else builder.get();
                try(okhttp3.Response response=HTTP.newCall(builder.build()).execute()){
                    String body=response.body()==null?"":response.body().string();
                    return new org.schabi.newpipe.extractor.downloader.Response(response.code(),
                            response.message(),response.headers().toMultimap(),body,
                            response.request().url().toString());
                }
            }
        });
        initialized=true;
    }

    public static void extract(String pageUrl,String cookies,Callback callback){
        if(callback==null)return;
        WORKERS.execute(()->{
            List<Variant> videos=new ArrayList<>(),audios=new ArrayList<>();
            String title="",error=null;
            try{
                String canonical=canonicalUrl(pageUrl);
                if(canonical==null)throw new IOException("رابط YouTube ليس صفحة فيديو صالحة");
                activeCookie=cookies==null?"":cookies;
                activeUserAgent=USER_AGENT;
                initialize();
                StreamInfo info=StreamInfo.getInfo(canonical);
                title=info.getName()==null?"":info.getName();
                for(VideoStream stream:info.getVideoStreams()){
                    if(stream==null||!stream.isUrl()||!isHttp(stream.getContent()))continue;
                    String mime="";
                    try{if(stream.getFormat()!=null&&stream.getFormat().getMimeType()!=null)mime=stream.getFormat().getMimeType().toLowerCase(Locale.ROOT);}catch(Exception ignored){}
                    if(mime.startsWith("audio/"))continue;
                    String label=stream.getResolution()==null?"فيديو":stream.getResolution();
                    if(!containsUrl(videos,stream.getContent()))videos.add(new Variant(stream.getContent(),label+" • صوت وصورة"));
                }
                for(AudioStream stream:info.getAudioStreams()){
                    if(stream==null||!stream.isUrl()||!isHttp(stream.getContent()))continue;
                    String label=stream.getAverageBitrate()>0?stream.getAverageBitrate()+" kbps":"صوت متاح";
                    if(stream.getAudioLocale()!=null)label+=" • "+stream.getAudioLocale().toLanguageTag();
                    if(!containsUrl(audios,stream.getContent()))audios.add(new Variant(stream.getContent(),label));
                }
                videos.sort(Comparator.comparingInt((Variant v)->height(v.label)).reversed());
                audios.sort(Comparator.comparingInt((Variant v)->bitrate(v.label)).reversed());
                if(videos.isEmpty()&&audios.isEmpty())error="لم يعرض YouTube مسارات مباشرة قابلة للتنزيل";
            }catch(Throwable failure){
                Log.e(TAG,"NewPipe extraction failed",failure);
                error=failure.getMessage()==null?"تعذر استخراج مسارات YouTube":failure.getMessage();
            }
            final List<Variant> videoResult=videos,audioResult=audios;
            final String finalTitle=title,finalError=error;
            new Handler(Looper.getMainLooper()).post(()->callback.onResult(videoResult,audioResult,finalTitle,finalError));
        });
    }

    private static boolean containsUrl(List<Variant> list,String url){for(Variant v:list)if(v.url.equals(url))return true;return false;}
    private static int height(String label){java.util.regex.Matcher m=java.util.regex.Pattern.compile("(\\d+)p").matcher(label);return m.find()?Integer.parseInt(m.group(1)):0;}
    private static int bitrate(String label){java.util.regex.Matcher m=java.util.regex.Pattern.compile("(\\d+) kbps").matcher(label);return m.find()?Integer.parseInt(m.group(1)):0;}
    private static boolean isHttp(String value){try{Uri u=Uri.parse(value);return u.getHost()!=null&&("http".equalsIgnoreCase(u.getScheme())||"https".equalsIgnoreCase(u.getScheme()));}catch(Exception e){return false;}}
    private static String canonicalUrl(String value){
        try{
            Uri uri=Uri.parse(value==null?"":value.trim());String host=uri.getHost();
            if(host==null)return null;host=host.toLowerCase(Locale.ROOT);
            if(!(host.equals("youtube.com")||host.endsWith(".youtube.com")||host.equals("youtu.be")))return null;
            String id=uri.getQueryParameter("v");
            if(id==null||id.isEmpty()){
                List<String> segments=uri.getPathSegments();
                if(segments!=null&&!segments.isEmpty())id=segments.get(segments.size()-1);
            }
            if(id==null||!id.matches("[A-Za-z0-9_-]{11}"))return null;
            return "https://www.youtube.com/watch?v="+id;
        }catch(Exception e){return null;}
    }
}
