package com.radio.mp3player

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.ContentUris
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.appcompat.app.AppCompatActivity
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private lateinit var mediaSession: MediaSessionCompat
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null
    private val scanExecutor = Executors.newSingleThreadExecutor()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createMediaSession()
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = true
            settings.allowContentAccess = true
            settings.allowUniversalAccessFromFileURLs = true
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            addJavascriptInterface(AudioBridge(), "AndroidAudio")
        }
        webView.webViewClient = WebViewClient()
        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                params: FileChooserParams?
            ): Boolean {
                pendingFileCallback?.onReceiveValue(null)
                pendingFileCallback = callback
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "audio/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                return try {
                    startActivityForResult(intent, FILE_REQUEST); true
                } catch (e: Exception) {
                    Log.e(TAG, "File chooser failed", e)
                    pendingFileCallback?.onReceiveValue(null)
                    pendingFileCallback = null
                    false
                }
            }
        }
        setContentView(webView)
        webView.loadUrl("file:///android_asset/www/index.html")

        // طلب صلاحية الإشعارات على أندرويد 13+
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                NOTIFICATION_PERMISSION_REQUEST
            )
        }
    }

    private fun createMediaSession() {
        mediaSession = MediaSessionCompat(this, TAG).apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = sendMediaCommand("play")
                override fun onPause() = sendMediaCommand("pause")
                override fun onSkipToNext() = sendMediaCommand("next")
                override fun onSkipToPrevious() = sendMediaCommand("previous")
                override fun onSeekTo(pos: Long) = sendMediaCommand("seek", pos)
            })
            setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            isActive = true
        }
        mediaSessionToken = mediaSession.sessionToken
        mediaCommandHandler = { cmd, value -> sendMediaCommand(cmd, value) }

        mediaSession.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, "Radio Mp3 Player")
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "Radio Mp3 Player")
                .build()
        )
        updateSessionState(false, 0L, 0L, 1f)
    }

    private fun sendMediaCommand(command: String, value: Long = 0L) {
        if (!::webView.isInitialized) return
        runOnUiThread {
            val js = "window.__nativeMediaCommand && window.__nativeMediaCommand('$command',$value)"
            webView.evaluateJavascript(js, null)
        }
    }

    private fun updateSessionState(playing: Boolean, positionMs: Long, durationMs: Long, speed: Float) {
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_SEEK_TO
        val state = if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(state, positionMs.coerceAtLeast(0L), speed.coerceIn(0f, 4f))
                .build()
        )
    }

    private fun hasAudioPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33)
            Manifest.permission.READ_MEDIA_AUDIO
        else
            Manifest.permission.READ_EXTERNAL_STORAGE
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    private inner class AudioBridge {
        @JavascriptInterface
        fun hasPermission(): Boolean = hasAudioPermission()

        @JavascriptInterface
        fun requestPermission() {
            runOnUiThread {
                val permission = if (Build.VERSION.SDK_INT >= 33)
                    Manifest.permission.READ_MEDIA_AUDIO
                else
                    Manifest.permission.READ_EXTERNAL_STORAGE
                ActivityCompat.requestPermissions(
                    this@MainActivity,
                    arrayOf(permission),
                    AUDIO_PERMISSION_REQUEST
                )
            }
        }

        @JavascriptInterface
        fun updateMediaMetadata(title: String?, artist: String?) {
            val t = title?.take(256) ?: "Radio Mp3 Player"
            val a = artist?.take(256) ?: "Radio Mp3 Player"
            runOnUiThread {
                mediaSession.setMetadata(
                    MediaMetadataCompat.Builder()
                        .putString(MediaMetadataCompat.METADATA_KEY_TITLE, t)
                        .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, a)
                        .build()
                )
            }
        }

        @JavascriptInterface
        fun updateMediaPlayback(playing: Boolean, positionMs: Long, durationMs: Long, speed: Float) {
            runOnUiThread {
                updateSessionState(playing, positionMs, durationMs, speed)
                val meta = mediaSession.controller.metadata
                val t = meta?.getString(MediaMetadataCompat.METADATA_KEY_TITLE) ?: "Radio Mp3 Player"
                val a = meta?.getString(MediaMetadataCompat.METADATA_KEY_ARTIST) ?: "Radio Mp3 Player"
                RadioPlaybackService.start(this@MainActivity, t.toString(), a.toString(), playing)
            }
        }

        @JavascriptInterface
        fun scanAudioAsync() {
            if (!hasAudioPermission()) {
                webView.post {
                    webView.evaluateJavascript(
                        "window.onAudioScanResult && window.onAudioScanResult('[]')",
                        null
                    )
                }
                return
            }
            scanExecutor.execute {
                val json = scanAudioFiles()
                val quoted = JSONObject.quote(json)
                webView.post {
                    webView.evaluateJavascript(
                        "window.onAudioScanResult && window.onAudioScanResult($quoted)",
                        null
                    )
                }
            }
        }
    }

    private fun scanAudioFiles(): String {
        val result = JSONArray()
        val collection = if (Build.VERSION.SDK_INT >= 29)
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        else
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.RELATIVE_PATH
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.DURATION} > 0"
        try {
            contentResolver.query(collection, projection, selection, null, null)?.use { c: Cursor ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val durationCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val mimeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                val pathCol = c.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
                while (c.moveToNext()) {
                    val id = c.getLong(idCol)
                    val uri = ContentUris.withAppendedId(collection, id)
                    result.put(
                        JSONObject()
                            .put("id", id)
                            .put("uri", uri.toString())
                            .put("name", c.getString(nameCol) ?: "Audio $id")
                            .put("size", c.getLong(sizeCol))
                            .put("duration", c.getLong(durationCol))
                            .put("type", c.getString(mimeCol) ?: "audio/*")
                            .put("path", if (pathCol >= 0) c.getString(pathCol) ?: "" else "")
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Audio scan failed", e)
        }
        return result.toString()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == AUDIO_PERMISSION_REQUEST) {
            val granted = grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            webView.evaluateJavascript(
                "window.onAudioPermissionResult && window.onAudioPermissionResult($granted)",
                null
            )
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == FILE_REQUEST) {
            val results = if (resultCode == Activity.RESULT_OK && data != null) {
                data.clipData?.let { clip ->
                    Array(clip.itemCount) { i ->
                        clip.getItemAt(i).uri.also { uri ->
                            try {
                                contentResolver.takePersistableUriPermission(
                                    uri,
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                                )
                            } catch (e: Exception) {
                                Log.w(TAG, "Persist permission failed", e)
                            }
                        }
                    }
                } ?: data.data?.let { uri ->
                    try {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (e: Exception) {
                        Log.w(TAG, "Persist permission failed", e)
                    }
                    arrayOf(uri)
                }
            } else null
            pendingFileCallback?.onReceiveValue(results)
            pendingFileCallback = null
        }
    }

    override fun onDestroy() {
        if (::mediaSession.isInitialized) {
            mediaSession.isActive = false
            mediaSession.release()
        }
        mediaSessionToken = null
        mediaCommandHandler = null
        RadioPlaybackService.stop(this)
        scanExecutor.shutdown()
        if (::webView.isInitialized) webView.destroy()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack()
        else super.onBackPressed()
    }

    companion object {
        private const val TAG = "RadioMP3Player"
        private const val FILE_REQUEST = 1001
        private const val AUDIO_PERMISSION_REQUEST = 1002
        private const val NOTIFICATION_PERMISSION_REQUEST = 1003

        var mediaCommandHandler: ((String, Long) -> Unit)? = null
        var mediaSessionToken: MediaSessionCompat.Token? = null
            private set
    }
}
