package com.carykees.dawnstep

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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
    /** The name of the group it is in. */
    @ColumnInfo(name = "group_name") val group: String? = null,
    /** Was on when its group was switched off, so the group's switch turns it back on. It doesn't ring meanwhile. */
    @ColumnInfo(defaultValue = "0") val paused: Boolean = false,
) {
    val challenge get() = Challenge(puzzle, difficulty)
}

@Dao
interface AlarmDao {
    @Query("SELECT * FROM alarms ORDER BY hour, minute") fun watch(): Flow<List<Alarm>>
    @Query("SELECT * FROM alarms") suspend fun all(): List<Alarm>
    @Query("SELECT * FROM alarms WHERE id = :id") suspend fun get(id: Long): Alarm?
    @Upsert suspend fun save(alarm: Alarm): Long
    @Upsert suspend fun saveAll(alarms: List<Alarm>)
    @Query("SELECT * FROM alarms WHERE group_name = :group") suspend fun inGroup(group: String): List<Alarm>
    @Query("UPDATE alarms SET group_name = :group WHERE id IN (:ids)") suspend fun setGroup(ids: Collection<Long>, group: String?)
    @Query("UPDATE alarms SET enabled = :on, paused = 0 WHERE id = :id") suspend fun setEnabled(id: Long, on: Boolean)
    @Query("DELETE FROM alarms WHERE id IN (:ids)") suspend fun delete(ids: Collection<Long>)
}

@Database(entities = [Alarm::class], version = 2, exportSchema = false)
abstract class Db : RoomDatabase() {
    abstract fun alarms(): AlarmDao

    companion object {
        /** Opens the alarms, first bringing those of an older version up to date. They must never be lost to an update. */
        fun open(context: Context, name: String) = Room.databaseBuilder(context, Db::class.java, name).addMigrations(GROUPS).build()

        private val GROUPS = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE alarms ADD COLUMN group_name TEXT")
                db.execSQL("ALTER TABLE alarms ADD COLUMN paused INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}

class App : Application() {
    /** Storage readable before the first unlock after a reboot, so overnight restarts don't lose alarms. */
    val early: Context by lazy { createDeviceProtectedStorageContext() }
    val db: Db by lazy { Db.open(early, "alarms.db") }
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
