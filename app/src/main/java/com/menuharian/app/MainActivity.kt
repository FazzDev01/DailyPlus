package com.menuharian.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.webkit.WebViewAssetLoader
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private lateinit var web: WebView
    private val pool = Executors.newCachedThreadPool()
    private val cancelled = Collections.synchronizedSet(mutableSetOf<String>())

    @Volatile private var ready = false
    private val initLock = Any()

    private var pendingGeoOrigin: String? = null
    private var pendingGeoCb: GeolocationPermissions.Callback? = null

    private val locPerm = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { res ->
        val ok = res.values.any { it }
        pendingGeoCb?.invoke(pendingGeoOrigin, ok, false)
        pendingGeoCb = null
        pendingGeoOrigin = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.parseColor("#F6F5FC")
        window.navigationBarColor = Color.parseColor("#F6F5FC")
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        web = WebView(this)
        setContentView(web)
        web.setBackgroundColor(Color.parseColor("#F6F5FC"))

        // Halaman dilayani dari https://appassets.androidplatform.net supaya jadi
        // "secure origin": geolocation, localStorage, dan audio jalan normal.
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            cacheMode = WebSettings.LOAD_DEFAULT
        }

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest
            ): WebResourceResponse? = loader.shouldInterceptRequest(request.url)
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                val granted = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED ||
                    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED
                if (granted) {
                    callback?.invoke(origin, true, false)
                } else {
                    pendingGeoOrigin = origin
                    pendingGeoCb = callback
                    locPerm.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                            Manifest.permission.ACCESS_FINE_LOCATION
                        )
                    )
                }
            }
        }

        web.addJavascriptInterface(Bridge(), "Android")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val js = "(function(){var s=document.querySelector('.screen.on');" +
                    "if(s&&s.id!=='home'){open_('home');return '1'}return '0'})()"
                web.evaluateJavascript(js) { r ->
                    if (r == null || !r.contains("1")) finish()
                }
            }
        })

        // Siapkan mesin yt-dlp di latar belakang
        pool.execute { try { ensureReady() } catch (_: Throwable) { } }

        web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
    }

    override fun onDestroy() {
        super.onDestroy()
        web.destroy()
    }

    // ---------- util ----------

    private fun ensureReady() {
        if (ready) return
        synchronized(initLock) {
            if (ready) return
            YoutubeDL.getInstance().init(applicationContext)
            FFmpeg.getInstance().init(applicationContext)
            ready = true
        }
    }

    private fun send(o: JSONObject) {
        runOnUiThread {
            web.evaluateJavascript(
                "window.nativeCb&&window.nativeCb(" + JSONObject.quote(o.toString()) + ")",
                null
            )
        }
    }

    private fun shortErr(e: Throwable): String {
        val m = e.message ?: return "Gagal"
        val line = m.lines().lastOrNull { it.contains("ERROR") }
            ?: m.lines().lastOrNull { it.isNotBlank() }
            ?: m
        return line.take(220)
    }

    private fun applyFormat(req: YoutubeDLRequest, plat: String, opt: String) {
        fun mp4(h: Int?) {
            val f = if (h != null) "[height<=$h]" else ""
            req.addOption("-f", "bv*$f[vcodec^=avc1]+ba[ext=m4a]/bv*$f+ba/b$f/b")
            req.addOption("--merge-output-format", "mp4")
        }
        when {
            opt == "MP3" -> {
                req.addOption("-f", "ba/b")
                req.addOption("-x")
                req.addOption("--audio-format", "mp3")
                req.addOption("--audio-quality", "0")
            }
            plat == "tiktok" ->
                if (opt == "wm") req.addOption("-f", "download/b")
                else req.addOption("-f", "b[format_id!=download]/b")
            plat == "youtube" -> when (opt) {
                "360p" -> mp4(360)
                "480p" -> mp4(480)
                "720p" -> mp4(720)
                "1080p" -> mp4(1080)
                "2K" -> mp4(1440)
                "4K" -> mp4(2160)
                else -> mp4(null)
            }
            else -> if (opt == "SD") mp4(480) else mp4(null)
        }
    }

    private fun saveToDownloads(f: File): String {
        val ext = f.extension.lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"
        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/MenuHarian"
            )
        }
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
            ?: throw IOException("Gagal membuat file di Download")
        contentResolver.openOutputStream(uri)?.use { out ->
            f.inputStream().use { it.copyTo(out) }
        } ?: throw IOException("Gagal menulis file")
        return f.name
    }

    // ---------- jembatan ke JavaScript ----------

    inner class Bridge {

        @JavascriptInterface
        fun isNative(): Boolean = true

        @JavascriptInterface
        fun info(url: String, seq: Int) {
            pool.execute {
                try {
                    ensureReady()
                    val i = YoutubeDL.getInstance().getInfo(url)
                    send(
                        JSONObject().put("t", "info").put("seq", seq).put("ok", true)
                            .put("title", i.title ?: "")
                            .put("thumb", i.thumbnail ?: "")
                            .put("dur", i.duration)
                            .put("by", i.uploader ?: "")
                    )
                } catch (e: Throwable) {
                    send(
                        JSONObject().put("t", "info").put("seq", seq).put("ok", false)
                            .put("err", shortErr(e))
                    )
                }
            }
        }

        @JavascriptInterface
        fun download(url: String, plat: String, opt: String, id: String) {
            pool.execute {
                val tmp = File(getExternalFilesDir(null) ?: cacheDir, "dl/$id")
                tmp.mkdirs()
                try {
                    ensureReady()
                    val req = YoutubeDLRequest(url)
                    req.addOption("--no-playlist")
                    req.addOption("--no-mtime")
                    req.addOption("-o", tmp.absolutePath + "/%(title).80s.%(ext)s")
                    applyFormat(req, plat, opt)

                    var last = 0L
                    YoutubeDL.getInstance().execute(req, id) { p, eta, _ ->
                        val now = System.currentTimeMillis()
                        if (now - last > 250) {
                            last = now
                            send(
                                JSONObject().put("t", "prog").put("id", id)
                                    .put("p", p.toDouble()).put("eta", eta)
                            )
                        }
                    }

                    val files = tmp.listFiles { f ->
                        f.isFile && !f.name.endsWith(".part") && !f.name.endsWith(".ytdl") &&
                            !f.name.endsWith(".temp")
                    }?.sortedByDescending { it.length() }.orEmpty()
                    if (files.isEmpty()) throw IOException("File hasil tidak ditemukan")

                    val name = saveToDownloads(files.first())
                    send(JSONObject().put("t", "done").put("id", id).put("ok", true).put("name", name))
                } catch (e: Throwable) {
                    val wasCancelled = cancelled.remove(id)
                    send(
                        JSONObject().put("t", "done").put("id", id).put("ok", false)
                            .put("cancel", wasCancelled)
                            .put("err", if (wasCancelled) "Dibatalkan" else shortErr(e))
                    )
                } finally {
                    tmp.deleteRecursively()
                }
            }
        }

        @JavascriptInterface
        fun cancel(id: String) {
            cancelled.add(id)
            pool.execute {
                try { YoutubeDL.getInstance().destroyProcessById(id) } catch (_: Throwable) { }
            }
        }

        @JavascriptInterface
        fun updateEngine() {
            pool.execute {
                val msg = try {
                    ensureReady()
                    val st = YoutubeDL.getInstance().updateYoutubeDL(applicationContext)
                    if (st != null && st.name.contains("ALREADY", true)) "Mesin sudah versi terbaru"
                    else "Mesin unduh diperbarui"
                } catch (e: Throwable) {
                    "Gagal memperbarui: " + shortErr(e).take(80)
                }
                send(JSONObject().put("t", "eng").put("msg", msg))
            }
        }
    }
}
