package com.personal.diecastgarage.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "cars")
data class Car(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val brand: String,
    val castingName: String,
    val series: String,
    val year: String,
    val colour: String,
    val notes: String,
    /** Absolute path of the cropped photo in the app's private storage. */
    val photoPath: String?,
    val confidence: String,
    val identifiedBy: String,
    val addedAt: Long = System.currentTimeMillis(),
)

@Dao
interface CarDao {
    @Query("SELECT * FROM cars ORDER BY addedAt DESC")
    fun all(): Flow<List<Car>>

    @Insert
    suspend fun insert(car: Car): Long

    @Update
    suspend fun update(car: Car)

    @Delete
    suspend fun delete(car: Car)
}

@Database(entities = [Car::class], version = 1, exportSchema = false)
abstract class GarageDb : RoomDatabase() {
    abstract fun cars(): CarDao

    companion object {
        @Volatile private var instance: GarageDb? = null
        fun get(context: Context): GarageDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, GarageDb::class.java, "garage.db")
                .build().also { instance = it }
        }
    }
}
