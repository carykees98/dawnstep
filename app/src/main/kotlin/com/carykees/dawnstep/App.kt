package com.carykees.dawnstep

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import com.carykees.dawnstep.core.Challenge
import com.carykees.dawnstep.core.Difficulty
import com.carykees.dawnstep.core.PuzzleType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@Entity(tableName = "alarms")
data class Alarm(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val hour: Int = 7,
    val minute: Int = 0,
    val days: Int = 0,
    val enabled: Boolean = true,
    val puzzle: PuzzleType = PuzzleType.MATH,
    val difficulty: Difficulty = Difficulty.MEDIUM,
    /** null means the phone's default alarm sound. */
    val sound: String? = null,
) {
    val challenge get() = Challenge(puzzle, difficulty)
}

@Dao
interface AlarmDao {
    @Query("SELECT * FROM alarms ORDER BY hour, minute") fun watch(): Flow<List<Alarm>>
    @Query("SELECT * FROM alarms") suspend fun all(): List<Alarm>
    @Query("SELECT * FROM alarms WHERE id = :id") suspend fun get(id: Long): Alarm?
    @Upsert suspend fun save(alarm: Alarm): Long
    @Query("UPDATE alarms SET enabled = :on WHERE id = :id") suspend fun setEnabled(id: Long, on: Boolean)
    @Query("DELETE FROM alarms WHERE id = :id") suspend fun delete(id: Long)
}

@Database(entities = [Alarm::class], version = 1, exportSchema = false)
abstract class Db : RoomDatabase() {
    abstract fun alarms(): AlarmDao
}

class App : Application() {
    /** Storage readable before the first unlock after a reboot, so overnight restarts don't lose alarms. */
    val early: Context by lazy { createDeviceProtectedStorageContext() }
    val db: Db by lazy { Room.databaseBuilder(early, Db::class.java, "alarms.db").build() }
    val scheduler by lazy { Scheduler(this) }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        scope.launch { db.alarms().watch().collect { WatchLink.publish(this@App, it) } }
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(QUIET_CHANNEL, "Alarm on screen", NotificationManager.IMPORTANCE_LOW).apply {
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            },
        )
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Ringing alarm", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Shows the puzzle while an alarm rings"
                setSound(null, null) // the ringing service plays the sound itself
                enableVibration(false)
                setBypassDnd(true)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            },
        )
    }

    companion object { const val CHANNEL = "ringing"; const val QUIET_CHANNEL = "on-screen" }
}

val Context.app get() = applicationContext as App
