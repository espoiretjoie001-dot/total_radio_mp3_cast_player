package com.radio.mp3player

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class MediaCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val command = intent.getStringExtra(EXTRA_COMMAND) ?: return
        try {
            MainActivity.mediaCommandHandler?.invoke(command, 0L)
        } catch (e: Exception) {
            android.util.Log.e("MediaCommandReceiver", "Command failed: $command", e)
        }
    }

    companion object {
        private const val ACTION = "com.radio.mp3player.MEDIA_COMMAND"
        private const val EXTRA_COMMAND = "command"

        fun buildIntent(context: Context, command: String): PendingIntent {
            val intent = Intent(context, MediaCommandReceiver::class.java).apply {
                action = ACTION
                putExtra(EXTRA_COMMAND, command)
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            else PendingIntent.FLAG_UPDATE_CURRENT
            return PendingIntent.getBroadcast(context, command.hashCode(), intent, flags)
        }
    }
}
