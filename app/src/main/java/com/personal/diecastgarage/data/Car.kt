package com.personal.diecastgarage.data

import android.content.Context
import androidx.room.ColumnInfo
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
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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

    // Valuation (loose, very good condition, USD). Null until the garage is valued.
    val valueLow: Double? = null,
    val valueHigh: Double? = null,
    /** "estimate", "web" or "manual" (see ValueMethod). Manual values are never overwritten automatically. */
    val valueMethod: String? = null,
    @ColumnInfo(defaultValue = "") val valueNote: String = "",
    /** Source URLs, one per line. */
    @ColumnInfo(defaultValue = "") val valueSources: String = "",
    /** When the value was set; null means "needs (re)valuing" (new car, or identification edited). */
    val valuedAt: Long? = null,
) {
    val hasValue get() = valueLow != null && valueHigh != null
}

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

    @Query("SELECT * FROM cars WHERE id = :id")
    suspend fun byId(id: Long): Car?
}

@Database(entities = [Car::class], version = 2, exportSchema = true)
abstract class GarageDb : RoomDatabase() {
    abstract fun cars(): CarDao

    companion object {
        @Volatile private var instance: GarageDb? = null
        fun get(context: Context): GarageDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, GarageDb::class.java, "garage.db")
                .addMigrations(MIGRATION_1_2)
                .build().also { instance = it }
        }

        /** v2 adds the valuation columns; existing cars keep everything and start unvalued. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cars ADD COLUMN valueLow REAL")
                db.execSQL("ALTER TABLE cars ADD COLUMN valueHigh REAL")
                db.execSQL("ALTER TABLE cars ADD COLUMN valueMethod TEXT")
                db.execSQL("ALTER TABLE cars ADD COLUMN valueNote TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE cars ADD COLUMN valueSources TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE cars ADD COLUMN valuedAt INTEGER")
            }
        }
    }
}
