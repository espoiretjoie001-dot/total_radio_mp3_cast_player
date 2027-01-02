package com.radio.mp3player

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.media.session.MediaSession
import android.media.session.PlaybackState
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
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private lateinit var mediaSession: MediaSession
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null
    private var mediaTitle = "Radio Mp3 Player"
    private var mediaArtist = "Radio Mp3 Player"
    private var mediaPlaying = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createNotificationChannel()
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
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "audio/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                return try {
                    startActivityForResult(intent, FILE_REQUEST)
                    true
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
        handleMediaIntent(intent)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_PERMISSION_REQUEST)
        }
    }

    private fun initMediaSession() {
        mediaSession = MediaSession(this, "RadioMp3PlayerSession").apply {
            setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = sendMediaAction("play")
                override fun onPause() = sendMediaAction("pause")
                override fun onSkipToNext() = sendMediaAction("next")
                override fun onSkipToPrevious() = sendMediaAction("previous")
                override fun onStop() = sendMediaAction("pause")
            })
            isActive = true
        }
        updateNativePlaybackState(false)
    }

    private fun sendMediaAction(action: String) {
        runOnUiThread {
            if (::webView.isInitialized) {
                webView.evaluateJavascript("window.__nativeMediaAction && window.__nativeMediaAction('$action')", null)
            }
        }
    }

    private fun updateNativePlaybackState(playing: Boolean) {
        mediaPlaying = playing
        if (!::mediaSession.isInitialized) return
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP
        mediaSession.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build()
        )
        updateMediaNotification()
    }

    private fun updateMediaNotification() {
        if (!::mediaSession.isInitialized) return
        val playPauseAction = if (mediaPlaying) ACTION_PAUSE else ACTION_PLAY
        val playPauseTitle = if (mediaPlaying) "إيقاف مؤقت" else "تشغيل"
        val playPauseIcon = if (mediaPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        builder.setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(mediaTitle)
            .setContentText(mediaArtist)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(mediaPlaying)
            .setOnlyAlertOnce(true)
            .setContentIntent(activityPendingIntent(null, REQUEST_OPEN))
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_previous, "السابق", activityPendingIntent(ACTION_PREVIOUS, REQUEST_PREVIOUS)).build())
            .addAction(Notification.Action.Builder(playPauseIcon, playPauseTitle, activityPendingIntent(playPauseAction, REQUEST_PLAY_PAUSE)).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_next, "التالي", activityPendingIntent(ACTION_NEXT, REQUEST_NEXT)).build())
        if (Build.VERSION.SDK_INT >= 21) {
            builder.setStyle(Notification.MediaStyle().setMediaSession(mediaSession.sessionToken).setShowActionsInCompactView(0, 1, 2))
        }
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            manager.notify(NOTIFICATION_ID, builder.build())
        }
    }

    private fun activityPendingIntent(action: String?, requestCode: Int): PendingIntent {
        val i = Intent(this, MainActivity::class.java).apply {
            if (action != null) this.action = action
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        return PendingIntent.getActivity(this, requestCode, i, flags)
    }

    private fun handleMediaIntent(intent: Intent?) {
        when (intent?.action) {
            ACTION_PLAY -> sendMediaAction("play")
            ACTION_PAUSE -> sendMediaAction("pause")
            ACTION_NEXT -> sendMediaAction("next")
            ACTION_PREVIOUS -> sendMediaAction("previous")
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleMediaIntent(intent)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "تشغيل الصوت", NotificationManager.IMPORTANCE_LOW).apply {
                description = "التحكم في الموسيقى والراديو من الإشعارات"
                setShowBadge(false)
            }
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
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
        @JavascriptInterface fun updateMediaSession(title: String?, artist: String?, playing: Boolean) {
            runOnUiThread {
                mediaTitle = title?.take(200)?.ifBlank { "Radio Mp3 Player" } ?: "Radio Mp3 Player"
                mediaArtist = artist?.take(200)?.ifBlank { "Radio Mp3 Player" } ?: "Radio Mp3 Player"
                mediaSession.setMetadata(android.media.MediaMetadata.Builder()
                    .putString(android.media.MediaMetadata.METADATA_KEY_TITLE, mediaTitle)
                    .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST, mediaArtist)
                    .putString(android.media.MediaMetadata.METADATA_KEY_ALBUM, "Radio Mp3 Player")
                    .build())
                updateNativePlaybackState(playing)
            }
        }
        @JavascriptInterface fun updatePlaybackState(playing: Boolean) {
            runOnUiThread { updateNativePlaybackState(playing) }
        }
        @JavascriptInterface fun scanAudio(): String {
            if (!hasAudioPermission()) return "[]"
            val result = JSONArray()
            val collection = if (Build.VERSION.SDK_INT >= 29) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val projection = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.MIME_TYPE, MediaStore.Audio.Media.RELATIVE_PATH)
            val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.DURATION} > 0"
            try {
                contentResolver.query(collection, projection, selection, null, "${MediaStore.Audio.Media.DISPLAY_NAME} COLLATE NOCASE ASC")?.use { c: Cursor ->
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
        if (requestCode == NOTIFICATION_PERMISSION_REQUEST && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            updateMediaNotification()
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
            pendingFileCallback?.onReceiveValue(results)
            pendingFileCallback = null
        }
    }

    override fun onDestroy() {
        if (::mediaSession.isInitialized) {
            mediaSession.isActive = false
            mediaSession.release()
        }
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
        private const val NOTIFICATION_PERMISSION_REQUEST = 1003
        private const val CHANNEL_ID = "radio_mp3_playback"
        private const val NOTIFICATION_ID = 4107
        private const val ACTION_PLAY = "com.radio.mp3player.PLAY"
        private const val ACTION_PAUSE = "com.radio.mp3player.PAUSE"
        private const val ACTION_NEXT = "com.radio.mp3player.NEXT"
        private const val ACTION_PREVIOUS = "com.radio.mp3player.PREVIOUS"
        private const val REQUEST_OPEN = 4108
        private const val REQUEST_PLAY_PAUSE = 4109
        private const val REQUEST_NEXT = 4110
        private const val REQUEST_PREVIOUS = 4111
    }
}
