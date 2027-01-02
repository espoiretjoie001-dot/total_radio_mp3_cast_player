package com.radio.mp3player

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.BitmapFactory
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

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null
    private lateinit var mediaSession: MediaSessionCompat
    private var mediaDuration = 0L

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initMediaSession()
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
            override fun onShowFileChooser(view: WebView?, callback: ValueCallback<Array<Uri>>?, params: FileChooserParams?): Boolean {
                pendingFileCallback?.onReceiveValue(null)
                pendingFileCallback = callback
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = "audio/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                return try { startActivityForResult(intent, FILE_REQUEST); true }
                catch (e: Exception) { Log.e(TAG, "File chooser failed", e); pendingFileCallback?.onReceiveValue(null); pendingFileCallback = null; false }
            }
        }
        setContentView(webView)
        webView.loadUrl("file:///android_asset/www/index.html")
    }

    private fun initMediaSession() {
        mediaSession = MediaSessionCompat(this, TAG).apply {
            setFlags(MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS)
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = sendPlayerCommand("play")
                override fun onPause() = sendPlayerCommand("pause")
                override fun onSkipToNext() = sendPlayerCommand("next")
                override fun onSkipToPrevious() = sendPlayerCommand("previous")
                override fun onSeekTo(pos: Long) { sendPlayerCommand("seek", pos.toString()) }
            })
            val icon = BitmapFactory.decodeResource(resources, R.mipmap.ic_launcher)
            setMetadata(MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, "Radio Mp3 Player")
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "Radio Mp3 Player")
                .putBitmap(MediaMetadataCompat.METADATA_KEY_ART, icon)
                .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, icon)
                .build())
            isActive = true
            setPlaybackState(PlaybackStateCompat.Builder()
                .setActions(PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or PlaybackStateCompat.ACTION_SEEK_TO)
                .setState(PlaybackStateCompat.STATE_PAUSED, 0L, 1f)
                .build())
        }
    }

    private fun sendPlayerCommand(command: String, value: String? = null) {
        runOnUiThread {
            if (!::webView.isInitialized) return@runOnUiThread
            val js = when (command) {
                "seek" -> "window.__nativeMediaCommand && window.__nativeMediaCommand('seek', ${value ?: "0"})"
                else -> "window.__nativeMediaCommand && window.__nativeMediaCommand('$command')"
            }
            webView.evaluateJavascript(js, null)
        }
    }

    private fun hasAudioPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    private inner class AudioBridge {
        @JavascriptInterface fun hasPermission(): Boolean = hasAudioPermission()
        @JavascriptInterface fun requestPermission() {
            runOnUiThread {
                val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
                ActivityCompat.requestPermissions(this@MainActivity, arrayOf(permission), AUDIO_PERMISSION_REQUEST)
            }
        }
        @JavascriptInterface fun updateMediaMetadata(title: String?, artist: String?) {
            runOnUiThread {
                if (!::mediaSession.isInitialized) return@runOnUiThread
                val icon = BitmapFactory.decodeResource(resources, R.mipmap.ic_launcher)
                mediaSession.setMetadata(MediaMetadataCompat.Builder()
                    .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title?.take(200) ?: "Radio Mp3 Player")
                    .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist?.take(200) ?: "Radio Mp3 Player")
                    .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, "Radio Mp3 Player")
                    .putBitmap(MediaMetadataCompat.METADATA_KEY_ART, icon)
                    .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, icon)
                    .build())
                mediaSession.isActive = true
            }
        }
        @JavascriptInterface fun updateMediaPlayback(playing: Boolean, positionMs: Long, durationMs: Long, speed: Float) {
            runOnUiThread {
                if (!::mediaSession.isInitialized) return@runOnUiThread
                val actions = PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or PlaybackStateCompat.ACTION_SEEK_TO
                val state = if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
                val safePosition = positionMs.coerceAtLeast(0L)
                val builder = PlaybackStateCompat.Builder().setActions(actions).setState(state, safePosition, if (speed > 0f) speed else 1f)
                if (durationMs > 0L) builder.setBufferedPosition(durationMs)
                mediaSession.setPlaybackState(builder.build())
                mediaDuration = durationMs
                mediaSession.isActive = true
            }
        }

        @JavascriptInterface fun scanAudio(): String {
            if (!hasAudioPermission()) return "[]"
            val result = JSONArray()
            val collection = if (Build.VERSION.SDK_INT >= 29) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val projection = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.MIME_TYPE, MediaStore.Audio.Media.RELATIVE_PATH)
            val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.DURATION} > 0"
            try {
                contentResolver.query(collection, projection, selection, null, null)?.use { c: Cursor ->
                    val idCol=c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val nameCol=c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                    val sizeCol=c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                    val durationCol=c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                    val mimeCol=c.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                    val pathCol=c.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
                    while(c.moveToNext()) {
                        val id=c.getLong(idCol)
                        val uri=ContentUris.withAppendedId(collection,id)
                        result.put(JSONObject().put("id",id).put("uri",uri.toString()).put("name",c.getString(nameCol) ?: "Audio $id")
                            .put("size",c.getLong(sizeCol)).put("duration",c.getLong(durationCol))
                            .put("type",c.getString(mimeCol) ?: "audio/*").put("path",if(pathCol>=0)c.getString(pathCol) ?: "" else ""))
                    }
                }
            } catch (e: Exception) { Log.e(TAG,"Audio scan failed",e) }
            return result.toString()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == AUDIO_PERMISSION_REQUEST) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            webView.evaluateJavascript("window.onAudioPermissionResult && window.onAudioPermissionResult($granted)", null)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == FILE_REQUEST) {
            val results = if (resultCode == Activity.RESULT_OK && data != null) {
                data.clipData?.let { clip -> Array(clip.itemCount) { i -> clip.getItemAt(i).uri.also { uri ->
                    try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) { Log.w(TAG,"Persist permission failed",e) }
                } } } ?: data.data?.let { uri ->
                    try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) { Log.w(TAG,"Persist permission failed",e) }
                    arrayOf(uri)
                }
            } else null
            pendingFileCallback?.onReceiveValue(results); pendingFileCallback = null
        }
    }

    override fun onDestroy() {
        if (::mediaSession.isInitialized) { mediaSession.isActive = false; mediaSession.release() }
        if (::webView.isInitialized) webView.destroy()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    companion object {
        private const val TAG = "RadioMP3Player"
        private const val FILE_REQUEST = 1001
        private const val AUDIO_PERMISSION_REQUEST = 1002
    }
}
