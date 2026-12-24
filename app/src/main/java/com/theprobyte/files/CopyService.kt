package com.theprobyte.files

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager

/**
 * A copy that lasts more than a second has a quiet line in the shade while it runs ("Copying 12 files · 42% ·
 * 2 min left", with Stop), so leaving Crate or turning the screen off never ends it part way. When it's done
 * while Crate is out of sight, the shade says so. Counts only, never a file's name. Without Android's
 * permission to show notifications it runs just the same, only unseen.
 */
class CopyService : Service() {
    private var awake: PowerManager.WakeLock? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == STOP) { Jobs.stop(); return START_NOT_STICKY }
        if (Jobs.running == 0) { stopSelf(); return START_NOT_STICKY }
        try {
            startForeground(ID, line(this, words, far, k), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            on = true
            // The phone stays awake enough to finish with its screen off.
            if (awake == null) awake = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "crate:copy")?.apply { setReferenceCounted(false); acquire(LONGEST) }
        } catch (e: Exception) {
            // Android said no (Crate had already left the screen): the copy carries on as long as it's let.
            stopSelf()
        }
        return START_NOT_STICKY
    }

    // Android gives this kind of work 6 hours a day.
    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }

    override fun onDestroy() {
        on = false
        awake?.let { if (it.isHeld) it.release() }
        awake = null
        super.onDestroy()
    }

    companion object {
        private const val STOP = "com.theprobyte.files.STOP"
        private const val GOING = "copying"
        private const val DONE = "copied"
        private const val ID = 1
        private const val DONE_ID = 2
        private const val LONGEST = 6 * 3600_000L
        private var on = false
        private var words = "Copying"
        private var far = ""
        private var k = 0f

        /** Whether the shade may show them. */
        fun allowed(ctx: Context) = ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        /** Android's own question, asked once before the first long copy (and from Settings › Feel). */
        fun ask(a: MainActivity) { if (!allowed(a)) a.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 9) }

        fun start(ctx: Context) {
            if (on) return
            try { ctx.startService(Intent(ctx, CopyService::class.java)) } catch (e: Exception) {}
        }

        fun stop(ctx: Context) {
            words = "Copying"; far = ""; k = 0f
            ctx.stopService(Intent(ctx, CopyService::class.java))
        }

        /** How far along it is now. */
        fun say(ctx: Context, w: String, f: String, at: Float) {
            words = w; far = f; k = at
            if (on && allowed(ctx)) ctx.getSystemService(NotificationManager::class.java)?.notify(ID, line(ctx, w, f, at))
        }

        /** It finished (or couldn't) while Crate was out of sight. */
        fun done(ctx: Context, w: String) {
            if (!allowed(ctx)) return
            channels(ctx)
            ctx.getSystemService(NotificationManager::class.java)?.notify(DONE_ID, Notification.Builder(ctx, DONE)
                .setSmallIcon(R.drawable.ic_shade).setColor(Retro.MUSTARD).setContentTitle(w).setContentIntent(open(ctx)).setAutoCancel(true).build())
        }

        /** Back in Crate: the pill says it, the shade needn't. */
        fun clearDone(ctx: Context) { ctx.getSystemService(NotificationManager::class.java)?.cancel(DONE_ID) }

        private fun open(ctx: Context) = PendingIntent.getActivity(ctx, 0,
            Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PendingIntent.FLAG_IMMUTABLE)

        private fun channels(ctx: Context) {
            val m = ctx.getSystemService(NotificationManager::class.java) ?: return
            m.createNotificationChannel(NotificationChannel(GOING, "Copies under way", NotificationManager.IMPORTANCE_LOW))
            m.createNotificationChannel(NotificationChannel(DONE, "Copies done", NotificationManager.IMPORTANCE_LOW))
        }

        private fun line(ctx: Context, w: String, f: String, at: Float): Notification {
            channels(ctx)
            val stop = PendingIntent.getService(ctx, 1, Intent(ctx, CopyService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
            return Notification.Builder(ctx, GOING)
                .setSmallIcon(R.drawable.ic_shade).setColor(Retro.MUSTARD)
                .setContentTitle(w).setContentText(f.ifEmpty { "Starting" })
                .setProgress(100, (at * 100).toInt(), f.isEmpty())
                .setContentIntent(open(ctx)).setOngoing(true).setOnlyAlertOnce(true)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(Notification.Action.Builder(null, "Stop", stop).build())
                .build()
        }
    }
}
