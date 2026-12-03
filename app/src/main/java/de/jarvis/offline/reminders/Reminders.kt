package de.jarvis.offline.reminders

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import de.jarvis.offline.*
import de.jarvis.offline.data.Repository
import de.jarvis.offline.domain.*
import java.time.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*

object Reminders {
    const val CHANNEL="jarvis.reminders"
    fun channel(c: Context) {
        c.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL,"Private Erinnerungen",NotificationManager.IMPORTANCE_HIGH).apply { lockscreenVisibility=Notification.VISIBILITY_SECRET })
    }
    private fun intent(c: Context,id: Long): PendingIntent = PendingIntent.getBroadcast(c,id.toInt(),Intent(c,ReminderReceiver::class.java).putExtra("id",id),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun exact(c: Context): Boolean = Build.VERSION.SDK_INT<31 || c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    fun schedule(c: Context, task: Task) {
        if(task.done || task.local.isEmpty()) return
        val at=LocalDateTime.parse(task.local).atZone(ZoneId.of(task.zone)).toInstant().toEpochMilli()
        val delay=(at-System.currentTimeMillis()).coerceAtLeast(0)
        val am=c.getSystemService(AlarmManager::class.java)
        try {
            if(exact(c)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at.coerceAtLeast(System.currentTimeMillis()+1000),intent(c,task.id))
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at.coerceAtLeast(System.currentTimeMillis()+1000),intent(c,task.id))
        } catch(_: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at.coerceAtLeast(System.currentTimeMillis()+1000),intent(c,task.id)) }
        // WorkManager is a delayed fallback, never a promise of exact delivery.
        val work=OneTimeWorkRequestBuilder<ReminderWorker>().setInitialDelay(delay,TimeUnit.MILLISECONDS).setInputData(workDataOf("id" to task.id)).build()
        WorkManager.getInstance(c).enqueueUniqueWork("reminder-${task.id}",ExistingWorkPolicy.REPLACE,work)
    }
    fun cancel(c: Context,id: Long) { c.getSystemService(AlarmManager::class.java).cancel(intent(c,id)); WorkManager.getInstance(c).cancelUniqueWork("reminder-$id") }
    fun restore(c: Context,repo: Repository) { repo.tasks().filter { !it.done && repo.setting("fired.${it.id}","")!=it.local }.forEach { schedule(c,it) } }
    @Synchronized fun fire(c: Context,id: Long) {
        val repo=(c.applicationContext as JarvisApp).repository
        val task=repo.tasks().firstOrNull { it.id==id && !it.done && it.local.isNotEmpty() } ?: return
        val at=LocalDateTime.parse(task.local).atZone(ZoneId.of(task.zone)).toInstant()
        if(at.isAfter(Instant.now().plusSeconds(2)) || repo.setting("fired.$id","")==task.local) return
        if(Build.VERSION.SDK_INT>=33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) return
        val open=PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n=NotificationCompat.Builder(c,CHANNEL).setSmallIcon(de.jarvis.offline.R.drawable.ic_jarvis).setContentTitle("JARVIS · Erinnerung")
            .setContentText("Eine Aufgabe ist fällig. Öffne JARVIS für Details.").setContentIntent(open).setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_SECRET).build()
        c.getSystemService(NotificationManager::class.java).notify(id.toInt(),n)
        repo.setting("fired.$id",task.local,true)
        val next=nextOccurrence(LocalDateTime.parse(task.local),ZoneId.of(task.zone),task.repeat,Instant.now())
        if(next!=null) { repo.moveTask(id,next.toString()); schedule(c,task.copy(local=next.toString())) }
    }
}
class ReminderReceiver: BroadcastReceiver() {
    override fun onReceive(context: Context,intent: Intent) {
        val pending=goAsync()
        CoroutineScope(Dispatchers.IO).launch { try { Reminders.fire(context,intent.getLongExtra("id",-1)) } finally { pending.finish() } }
    }
}
class RescheduleReceiver: BroadcastReceiver() {
    override fun onReceive(context: Context,intent: Intent) {
        if(intent.action !in setOf(Intent.ACTION_BOOT_COMPLETED,Intent.ACTION_TIMEZONE_CHANGED,Intent.ACTION_TIME_CHANGED,AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)) return
        val pending=goAsync()
        CoroutineScope(Dispatchers.IO).launch { try { Reminders.restore(context,(context.applicationContext as JarvisApp).repository) } finally { pending.finish() } }
    }
}
class ReminderWorker(c: Context,p: WorkerParameters): CoroutineWorker(c,p) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) { try { Reminders.fire(applicationContext,inputData.getLong("id",-1)); Result.success() } catch(_:Exception) { Result.retry() } }
}
