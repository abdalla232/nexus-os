package com.nexus.os

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import kotlinx.coroutines.*

/** Process-owned chat state survives activity recreation and navigation, not process death.
 * Saved Keystore pairing and completed turns provide cold-start recovery. */
internal object NexusSession {
    private var instance: NexusChatState? = null
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    fun state(context: Context): NexusChatState =
        instance ?: NexusChatState(context.applicationContext).also { instance = it }
}

/** User-controlled foreground connection; never starts trading or a remote server. */
class NexusConnectionService : Service() {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loop: Job? = null
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val state = NexusSession.state(this)
        if(intent?.action == ACTION_STOP){
            state.setBackgroundEnabled(false)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if(!state.keepAlive || !state.wantsConnection){
            stopSelf()
            return START_NOT_STICKY
        }
        val manager = requireNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"Nexus connection",NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this,1,Intent(this,NexusConnectionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val arabic = getSharedPreferences("nexus",MODE_PRIVATE).getBoolean("arabic",true)
        val notification = Notification.Builder(this,CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(if(arabic) "اتصال Nexus بالخلفية" else "Nexus background connection")
            .setContentText(if(arabic) "إعادة اتصال محلية ومحافظة على المحادثة" else "Local reconnect and active chat")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null,if(arabic) "إيقاف الخلفية" else "Stop background",stop).build())
            .build()
        startForeground(NOTIFICATION,notification)
        if(loop?.isActive!=true) loop=worker.launch {
            while(isActive && state.keepAlive && state.wantsConnection){
                state.refreshConnection()
                delay(15000)
            }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy(){
        worker.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL="nexus_connection"
        private const val NOTIFICATION=18765
        private const val ACTION_STOP="com.nexus.os.STOP_BACKGROUND_CONNECTION"
        fun start(context:Context){
            context.startForegroundService(Intent(context,NexusConnectionService::class.java))
        }
        fun stop(context:Context){
            context.stopService(Intent(context,NexusConnectionService::class.java))
        }
    }
}
