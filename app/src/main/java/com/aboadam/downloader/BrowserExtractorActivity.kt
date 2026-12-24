package com.aboadam.downloader

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.WindowManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.Executors

/** Cast-style browser capture. Does not bypass DRM or login/access controls. */
class BrowserExtractorActivity : Activity() {
    private data class MediaItem(val url:String,var title:String,val label:String,val type:Int,val format:String,val headers:Map<String,String>)
    private val executor=Executors.newFixedThreadPool(3)
    private val items=mutableListOf<MediaItem>()
    private val lock=Any()
    private val manifests=HashSet<String>()
    private lateinit var web:WebView
    private lateinit var address:EditText
    private lateinit var results:LinearLayout
    private lateinit var status:TextView
    @Volatile private var pageUrl=""
    private var webUserAgent=""
    private val quickFallbackPages=HashSet<String>()
    @Volatile private var pageTitle="فيديو من المتصفح"
    @Volatile private var pageThumbnail=""
    private var selected:MediaItem?=null
    private val hiddenCapture get() = intent.getBooleanExtra(EXTRA_HIDDEN_CAPTURE, false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var hiddenFinishRunnable: Runnable? = null
    @Volatile private var pendingSpecialExtractors = 0
    private var hiddenCaptureDeadlineAtMs = 0L
    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        CookieManager.getInstance().setAcceptCookie(true)
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(10),dp(8),dp(10),dp(8));setBackgroundColor(0xFF0A1120.toInt())}
        root.addView(TextView(this).apply{text="AboAdam • متصفح استخراج الفيديو";textSize=17f;setTextColor(Color.WHITE);setPadding(dp(6),dp(4),dp(6),dp(8))})
        val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        address=EditText(this).apply{
            setSingleLine(true);hint="أدخل رابط الصفحة";textSize=13f;setTextColor(Color.WHITE);setHintTextColor(0xFF9EACC4.toInt())
            setPadding(dp(10),0,dp(10),0);setBackgroundColor(0xFF1B2942.toInt())
            setText(intent.getStringExtra(EXTRA_START_URL).orEmpty())
        }
        row.addView(address,LinearLayout.LayoutParams(0,dp(46),1f))
        row.addView(Button(this).apply{text="فتح";setOnClickListener{loadAddress()}},LinearLayout.LayoutParams(dp(68),dp(46)))
        root.addView(row)
        web=WebView(this).apply{
            settings.javaScriptEnabled=true;settings.domStorageEnabled=true;settings.mediaPlaybackRequiresUserGesture=!hiddenCapture
            settings.userAgentString=castCompatibleUserAgent(intent.getStringExtra(EXTRA_START_URL).orEmpty())
            webUserAgent=settings.userAgentString
            addJavascriptInterface(Bridge(),"AboAdamBridge");webChromeClient=object:WebChromeClient(){
                override fun onReceivedTitle(view:WebView?,title:String?){
                    super.onReceivedTitle(view,title)
                    val candidate=title?.trim().orEmpty()
                    if(isUsefulPageTitle(candidate))pageTitle=candidate.take(160)
                }
            }
            webViewClient=object:WebViewClient(){
                override fun onPageStarted(view:WebView?,url:String?,favicon:android.graphics.Bitmap?){super.onPageStarted(view,url,favicon);if(!url.isNullOrBlank()){pageUrl=url;address.setText(url);status.text="جاري فحص مشغل الصفحة وطلبات الفيديو..."}}
                override fun onPageFinished(view:WebView?,url:String?){super.onPageFinished(view,url);if(!url.isNullOrBlank()){pageUrl=url;runQuickFallback(url)};view?.evaluateJavascript(SNIFFER,null);if(hiddenCapture)view?.evaluateJavascript(HIDDEN_AUTOPLAY,null);status.text="شغّل الفيديو داخل الصفحة إذا لم تظهر روابط بعد."}
                override fun shouldInterceptRequest(view:WebView?,request:WebResourceRequest?):android.webkit.WebResourceResponse?{
                    if(request!=null&&request.method.equals("GET",true)){
                        val u=request.url.toString()
                        if(isMediaRequest(u,request.requestHeaders))observe(u,headers(request.requestHeaders,u))
                    }
                    return super.shouldInterceptRequest(view,request)
                }
            }
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        root.addView(web,LinearLayout.LayoutParams(-1,0,1f))
        status=TextView(this).apply{text="افتح صفحة فيديو أو شغّل الفيديو لالتقاط مساراته.";textSize=12f;setTextColor(0xFFB8C7E0.toInt());setPadding(dp(4),dp(6),dp(4),dp(4))}
        root.addView(status)
        val scroll=ScrollView(this);results=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};scroll.addView(results)
        root.addView(scroll,LinearLayout.LayoutParams(-1,dp(150)))
        val actions=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        actions.addView(Button(this).apply{text="استخدام الفيديو";setOnClickListener{choose(1)}},LinearLayout.LayoutParams(0,dp(48),1f))
        actions.addView(Button(this).apply{text="استخدام الصوت";setOnClickListener{choose(2)}},LinearLayout.LayoutParams(0,dp(48),1f))
        root.addView(actions)
        if(hiddenCapture){root.removeAllViews();root.setPadding(0,0,0,0);root.setBackgroundColor(Color.TRANSPARENT);web.alpha=0.01f;web.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO;root.addView(web,LinearLayout.LayoutParams(1,1));window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT));window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);window.setWindowAnimations(0)}
        setContentView(root)
        if(address.text.isNotBlank())loadAddress()
        if(hiddenCapture){hiddenCaptureDeadlineAtMs=SystemClock.elapsedRealtime()+30000L;mainHandler.postDelayed({finishHiddenCapture(true)},30000L)}
    }

    private fun loadAddress(){
        var u=address.text.toString().trim();if(u.isBlank())return
        if(!u.startsWith("http://",true)&&!u.startsWith("https://",true))u="https://"+u
        val uri=runCatching{Uri.parse(u)}.getOrNull()
        if(uri?.host.isNullOrBlank()||(uri?.scheme!="http"&&uri?.scheme!="https")){status.text="الرابط غير صالح.";return}
        address.setText(u);pageUrl=u;val ua=castCompatibleUserAgent(u);if(web.settings.userAgentString!=ua){web.settings.userAgentString=ua;webUserAgent=ua};web.loadUrl(u)
    }
    private inner class Bridge{
        @JavascriptInterface fun report(raw:String){
            runCatching{
                val j=JSONObject(raw);val title=j.optString("title").take(160).ifBlank{pageTitle};val thumbnail=j.optString("thumbnail");if(thumbnail.startsWith("https://")||thumbnail.startsWith("http://"))pageThumbnail=thumbnail;val active=j.optString("active")
                if(isUsefulPageTitle(title))pageTitle=title.take(160)
                if(active.isNotBlank()&&isHttp(active))observe(active,headers(emptyMap(),active),title,1)
                val a=j.optJSONArray("resources")?:return
                for(i in 0 until minOf(a.length(),60)){val u=a.optString(i);if(isMediaRequest(u,null))observe(u,headers(emptyMap(),u),title)}
            }
        }
    }
    private fun isUsefulPageTitle(value:String):Boolean{
        val title=value.trim()
        if(title.isBlank()||title.equals("فيديو من المتصفح",true))return false
        if(title.length<3||title.length>180)return false
        val normalized=title.lowercase(Locale.ROOT).replace(Regex("\\s+")," ").trim()
        if(normalized in setOf("tiktok","tiktok - make your day","home | tiktok","for you | tiktok","threads","instagram","facebook","فيديو من المتصفح"))return false
        if(normalized.startsWith("tiktok -")||normalized.startsWith("watch ")&&normalized.endsWith(" on tiktok"))return false
        if(normalized.startsWith("http://")||normalized.startsWith("https://"))return false
        if(normalized.matches(Regex("[a-z0-9_-]{24,}")))return false
        return true
    }
    private fun isHttp(u:String)=u.startsWith("http://",true)||u.startsWith("https://",true)
    private fun runQuickFallback(url:String){
        val host=runCatching{Uri.parse(url).host.orEmpty().lowercase(Locale.ROOT)}.getOrDefault("")
        val isX = host=="x.com"||host.endsWith(".x.com")||host=="twitter.com"||host.endsWith(".twitter.com")
        val isYouTube = host=="youtube.com"||host.endsWith(".youtube.com")||host=="youtu.be"||host.endsWith(".youtu.be")
        if(isYouTube){
            synchronized(quickFallbackPages){if(!quickFallbackPages.add(url))return}
            pendingSpecialExtractors++
            val pageCookies=runCatching{CookieManager.getInstance().getCookie(url)}.getOrNull()
            YoutubePageQualityExtractor.extract(url,pageCookies,object:YoutubePageQualityExtractor.Callback{
                override fun onResult(videos:List<YoutubePageQualityExtractor.Variant>,audios:List<YoutubePageQualityExtractor.Variant>,title:String,error:String?){
                    val ua=YoutubePageQualityExtractor.streamUserAgent()
                    val mediaHeaders=linkedMapOf("user-agent" to ua,"referer" to "https://www.youtube.com/","origin" to "https://www.youtube.com")
                    if(!pageCookies.isNullOrBlank())mediaHeaders["cookie"]=pageCookies
                    videos.forEach{v->add(v.url,title.ifBlank{pageTitle},"YouTube • "+v.label,1,"best",mediaHeaders)}
                    audios.forEach{a->add(a.url,title.ifBlank{pageTitle},"YouTube • صوت "+a.label,2,"bestaudio/best",mediaHeaders)}
                    pendingSpecialExtractors=(pendingSpecialExtractors-1).coerceAtLeast(0)
                    if(hiddenCapture)scheduleHiddenFinish()
                }
            })
            return
        }
        if(!(host=="tiktok.com"||host.endsWith(".tiktok.com")||host=="facebook.com"||host.endsWith(".facebook.com")||host=="instagram.com"||host.endsWith(".instagram.com")||isX||host=="threads.net"||host.endsWith(".threads.net")||host=="threads.com"||host.endsWith(".threads.com")))return
        synchronized(quickFallbackPages){if(!quickFallbackPages.add(url))return}
        if(isX){
            pendingSpecialExtractors++
            XMediaSyndicationExtractor.extract(url,object:XMediaSyndicationExtractor.Callback{
                override fun onResult(variants:List<XMediaSyndicationExtractor.Variant>,error:String?){
                    val xHeaders=linkedMapOf("user-agent" to "Googlebot","referer" to "https://platform.twitter.com/","accept" to "*/*")
                    variants.forEach{v->add(v.url,pageTitle,"X • "+v.label,1,"best",xHeaders)}
                    pendingSpecialExtractors=(pendingSpecialExtractors-1).coerceAtLeast(0)
                    if(hiddenCapture)scheduleHiddenFinish()
                }
            })
        }
        val cookies=runCatching{CookieManager.getInstance().getCookie(url)}.getOrNull()
        FastMediaExtractor.extractDirectMedia(url,cookies,object:FastMediaExtractor.ExtractorCallback{
            override fun onSuccess(videoUrl:String,platform:String){add(videoUrl,pageTitle,platform+" • استخراج صفحة احتياطي",1,"best",headers(emptyMap(),videoUrl))}
            override fun onError(error:String){ }
        })
    }
    private fun isMediaRequest(u:String,h:Map<String,String>?):Boolean{
        if(!isHttp(u))return false
        val l=u.lowercase(Locale.ROOT)
        if(l.matches(Regex(".*\\.(jpg|jpeg|png|webp|gif|svg|css|js|ts|m4s)([?#].*)?$")))return false
        val accept=h?.entries?.firstOrNull{it.key.equals("accept",true)}?.value.orEmpty().lowercase(Locale.ROOT)
        val dest=h?.entries?.firstOrNull{it.key.equals("sec-fetch-dest",true)}?.value.orEmpty()
        return l.matches(Regex(".*\\.(mp4|m4v|m3u8|mpd|webm|mov|m4a|mp3|aac|opus)([?#].*)?$"))||
            l.contains("videoplayback")||l.contains("mime_type=video")||l.contains("mime_type=audio")||
            l.contains("/video/")||accept.contains("video/")||accept.contains("audio/")||dest.equals("video",true)
    }
    private fun headers(src:Map<String,String>?,u:String):Map<String,String>{
        val out=linkedMapOf<String,String>()
        src?.forEach{(k,v)->val key=k.lowercase(Locale.ROOT);if(key in setOf("user-agent","referer","origin","accept","accept-language")&&v.length<=2048&&!v.contains('\r')&&!v.contains('\n'))out[key]=v}
        if(!out.containsKey("user-agent"))out["user-agent"]=webUserAgent
        if(!out.containsKey("referer")&&pageUrl.isNotBlank())out["referer"]=pageUrl
        runCatching{val c=CookieManager.getInstance().getCookie(u);if(!c.isNullOrBlank()&&c.length<=8192&&!c.contains('\r')&&!c.contains('\n'))out["cookie"]=c}
        return out
    }
    private fun observe(u:String,h:Map<String,String>,title:String=pageTitle,forced:Int=0){
        if(!isHttp(u))return
        val l=u.lowercase(Locale.ROOT)
        if(l.contains(".m3u8")||l.contains("mpegurl")){
            synchronized(manifests){if(!manifests.add(u))return}
            executor.execute{
                val variants=HlsVariantExtractor.extract(u,h)
                if(variants.isEmpty())add(u,title,"HLS • قائمة تشغيل",1,"best",h)
                variants.forEach{v->add(v.url,title,"HLS • "+v.label,1,"best",h);v.audioUrl?.takeIf{isHttp(it)}?.let{a->add(a,title,"HLS • صوت منفصل",2,"bestaudio/best",h)}}
            };return
        }
        if(l.contains(".mpd")||l.contains("dash+xml")){
            synchronized(manifests){if(!manifests.add(u))return}
            executor.execute{
                val reps=DashRepresentationExtractor.extract(u,h)
                if(reps.isEmpty())add(u,title,"DASH • بث متكيف",1,"bestvideo+bestaudio/best",h)
                reps.forEach{r->val f=if(r.height>0)"bestvideo[height<="+r.height+"]+bestaudio/best[height<="+r.height+"]" else "bestvideo+bestaudio/best";add(u,title,"DASH • "+r.label,1,f,h)}
            };return
        }
        executor.execute{
            // YouTube's signed videoplayback URLs often have no file extension. Trust
            // the explicit MIME query parameter before probing the remote stream; probing
            // segmented/range URLs can otherwise mislabel video-only tracks as audio.
            val queryMime=runCatching{
                val uri=Uri.parse(u)
                (uri.getQueryParameter("mime_type") ?: uri.getQueryParameter("mime")).orEmpty().lowercase(Locale.ROOT)
            }.getOrDefault("")
            val type=when{
                forced!=0->forced
                queryMime.startsWith("video/")->1
                queryMime.startsWith("audio/")->2
                l.matches(Regex(".*\\.(m4a|mp3|aac|opus)([?#].*)?$"))->2
                else->{val inspected=Mp4TrackInspector.inspect(u,h);if(inspected==0)1 else inspected}
            }
            add(u,title,if(type==2)"مسار صوت مباشر" else "فيديو مباشر",type,if(type==2)"bestaudio/best" else "best",h)
        }
    }
    private fun add(u:String,title:String,label:String,type:Int,format:String,h:Map<String,String>){
        if(!isHttp(u)||type !in 1..2)return
        val item=MediaItem(u,title.ifBlank{"فيديو من المتصفح"},label,type,format,LinkedHashMap(h))
        runOnUiThread{
            synchronized(lock){
                val existing=items.firstOrNull{it.url==item.url&&it.type==item.type&&it.format==item.format}
                if(existing!=null){
                    if(isUsefulPageTitle(item.title)&&(!isUsefulPageTitle(existing.title)||existing.title=="فيديو من المتصفح"))existing.title=item.title
                    return@synchronized
                }
                if(items.size>=40)return@synchronized
                items.add(item);if(selected==null&&type==1)selected=item
                if(hiddenCapture){scheduleHiddenFinish();status.text="تم التقاط مسار وسائط";return@synchronized}
                results.addView(Button(this).apply{
                    text=(if(type==1)"🎬 " else "🎵 ")+label+" • "+item.title.take(42);isAllCaps=false
                    setOnClickListener{selected=item;status.text="تم تحديد: "+item.label}
                },LinearLayout.LayoutParams(-1,dp(44)))
                status.text="تم العثور على "+items.size+" مسار. شغّل الفيديو لاكتشاف جودات إضافية."
            }
        }
    }
    private fun scheduleHiddenFinish(delayMs:Long=4000L){
        if(!hiddenCapture||isFinishing)return
        hiddenFinishRunnable?.let(mainHandler::removeCallbacks)
        hiddenFinishRunnable=Runnable{finishHiddenCapture(false)}
        mainHandler.postDelayed(hiddenFinishRunnable!!,delayMs)
    }
    private fun finishHiddenCapture(force:Boolean=false){
        if(!hiddenCapture||isFinishing)return
        if(!force&&pendingSpecialExtractors>0&&SystemClock.elapsedRealtime()<hiddenCaptureDeadlineAtMs){
            scheduleHiddenFinish(1200L);return
        }
        val payload=ArrayList<String>()
        synchronized(lock){items.forEach{item->val h=JSONObject();item.headers.forEach{(k,v)->h.put(k,v)};payload.add(JSONObject().put("url",item.url).put("title",item.title).put("label",item.label).put("type",item.type).put("format",item.format).put("headers",h).toString())}}
        setResult(RESULT_OK,Intent().putStringArrayListExtra(EXTRA_CAPTURED_ITEMS,payload).putExtra("browser_page_title",pageTitle).putExtra("browser_page_thumbnail",pageThumbnail));finish()
    }
    private fun castCompatibleUserAgent(url:String):String{val host=runCatching{Uri.parse(url).host.orEmpty().lowercase(Locale.ROOT)}.getOrDefault("");val desktop=host=="instagram.com"||host.endsWith(".instagram.com")||host=="threads.net"||host.endsWith(".threads.net")||host=="threads.com"||host.endsWith(".threads.com")||host=="x.com"||host.endsWith(".x.com")||host=="twitter.com"||host.endsWith(".twitter.com");val mobile="Mozilla/5.0 (Linux; Android 14; Mobile; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.6478.122 Mobile Safari/537.36";return if(desktop)mobile.replace(Regex("\\(Linux; Android [^)]+\\)"),"(Windows NT 10.0; Win64; x64)").replace(" Mobile","") else mobile}
    private fun choose(type:Int){
        val item=synchronized(lock){selected?.takeIf{it.type==type}?:items.firstOrNull{it.type==type}}
        if(item==null){status.text=if(type==1)"لم يتم التقاط فيديو بعد." else "لم يتم التقاط صوت بعد.";return}
        val opts=ArrayList<String>()
        item.headers.forEach{(k,v)->if(k in setOf("user-agent","referer","origin","accept","accept-language","cookie")&&v.isNotBlank()){opts.add("--add-headers");opts.add(k+": "+v)}}
        setResult(RESULT_OK,Intent().apply{
            putExtra(EXTRA_URL,item.url);putExtra(EXTRA_MODE,if(type==2)"mp3" else "video");putExtra(EXTRA_FORMAT,item.format)
            putStringArrayListExtra(EXTRA_OPTIONS,opts);putExtra(EXTRA_TITLE,item.title)
        });finish()
    }
    override fun onDestroy(){hiddenFinishRunnable?.let(mainHandler::removeCallbacks);mainHandler.removeCallbacksAndMessages(null);runCatching{web.stopLoading();web.loadUrl("about:blank");web.removeJavascriptInterface("AboAdamBridge");web.destroy()};executor.shutdownNow();super.onDestroy()}

    companion object{
        const val EXTRA_START_URL="browser_start_url"
        const val EXTRA_HIDDEN_CAPTURE="browser_hidden_capture"
        const val EXTRA_CAPTURED_ITEMS="browser_captured_items"
        const val EXTRA_URL="browser_selected_url"
        const val EXTRA_MODE="browser_selected_type"
        const val EXTRA_FORMAT="browser_selected_format"
        const val EXTRA_OPTIONS="browser_extra_options"
        const val EXTRA_TITLE="browser_selected_title"
        private val SNIFFER="""
            (function(){
              if(window.__aboAdamCaptureInstalled)return;window.__aboAdamCaptureInstalled=true;
              function scan(){try{
                var v=document.querySelector('video');
                function useful(t){t=(t||'').trim();return t.length>=3&&t.length<=180&&!/^TikTok(\\s*[-|:]|$)/i.test(t)&&!/^https?:\\/\\//i.test(t)&&!/^[a-z0-9_-]{24,}$/i.test(t);}
                function findDesc(root){var stack=[root],seen=0;while(stack.length&&seen++<12000){var x=stack.pop();if(!x||typeof x!=='object')continue;if(x.itemStruct&&typeof x.itemStruct.desc==='string'&&useful(x.itemStruct.desc))return x.itemStruct.desc;if(typeof x.desc==='string'&&useful(x.desc)&&x.video)return x.desc;for(var k in x){if(x[k]&&typeof x[k]==='object')stack.push(x[k]);}}return '';}
                var title='';
                var meta=document.querySelector('meta[property="og:title"]');
                var twitter=document.querySelector('meta[name="twitter:title"]');
                if(meta&&useful(meta.content))title=meta.content;
                if(!title&&twitter&&useful(twitter.content))title=twitter.content;
                if(!title){var h=document.querySelector('[data-e2e="browse-video-desc"],[data-e2e="video-desc"],h1');if(h&&useful(h.innerText))title=h.innerText;}
                if(!title){var state=document.querySelector('script#__UNIVERSAL_DATA_FOR_REHYDRATION__');if(state){try{title=findDesc(JSON.parse(state.textContent||'{}'));}catch(e){}}}
                if(!title){var sigi=document.querySelector('script#SIGI_STATE');if(sigi){try{title=findDesc(JSON.parse(sigi.textContent||'{}'));}catch(e){}}}
                if(!title&&useful(document.title))title=document.title;
                var thumbnail=(document.querySelector('meta[property="og:image"]')||document.querySelector('meta[name="twitter:image"]')||{}).content||'';
                var resources=performance.getEntriesByType('resource').map(function(x){return x.name;})
                  .filter(function(u){return /\\.(mp4|m4v|m3u8|mpd|webm|mov|m4a|mp3|aac)([?#]|$)|videoplayback|mime_type=(video|audio)/i.test(u);}).slice(-60);
                var active=v?(v.currentSrc||v.src||''):'';
                if(window.AboAdamBridge)window.AboAdamBridge.report(JSON.stringify({title:title,thumbnail:thumbnail,active:active,resources:resources}));
              }catch(e){}}
              scan();setInterval(scan,1400);
            })();
        """.trimIndent()
        private const val HIDDEN_AUTOPLAY="(function(){var v=document.querySelector('video');if(v&&v.paused){try{v.muted=true;v.defaultMuted=true;v.playsInline=true;var p=v.play();if(p&&p.catch)p.catch(function(){});}catch(e){}}})();"
    }
}
