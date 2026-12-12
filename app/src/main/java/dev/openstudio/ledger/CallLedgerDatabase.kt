package dev.openstudio.ledger

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "calls")
data class CallRecord(
    @PrimaryKey val id: String,
    val number: String,
    val displayName: String?,
    val startedAt: Long,
    val durationMs: Long,
    val stir: String,
    val disposition: String,
    val sha256: String,
    val wavPath: String,
    val transcript: String,
    val nodePath: String,
)

@Dao
interface CallRecordDao {
    @Query("SELECT * FROM calls ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<CallRecord>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: CallRecord)
}

@Database(entities = [CallRecord::class], version = 1, exportSchema = false)
abstract class CallLedgerDatabase : RoomDatabase() {
    abstract fun calls(): CallRecordDao

    companion object {
        @Volatile private var instance: CallLedgerDatabase? = null

        fun get(context: Context): CallLedgerDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    CallLedgerDatabase::class.java,
                    "openstudio-ledger.db",
                ).build().also { instance = it }
            }
        }
    }
}

class WavWriter(file: File, private val sampleRate: Int) {
    private val pcm = FileOutputStream(file)
    private var frames = 0

    fun write(samples: ShortArray) {
        if (samples.isEmpty()) return
        val bytes = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val v = samples[i].toInt()
            bytes[i * 2] = (v and 0xff).toByte()
            bytes[i * 2 + 1] = ((v shr 8) and 0xff).toByte()
        }
        pcm.write(bytes)
        frames += samples.size
    }

    fun close() {
        pcm.flush()
        pcm.close()
    }

    fun finish(file: File) {
        close()
        val raw = file.readBytes()
        val header = ByteArray(44)
        fun str(offset: Int, text: String) {
            text.forEachIndexed { index, c -> header[offset + index] = c.code.toByte() }
        }
        fun u32(offset: Int, value: Int) {
            header[offset] = (value and 0xff).toByte()
            header[offset + 1] = ((value shr 8) and 0xff).toByte()
            header[offset + 2] = ((value shr 16) and 0xff).toByte()
            header[offset + 3] = ((value shr 24) and 0xff).toByte()
        }
        fun u16(offset: Int, value: Int) {
            header[offset] = (value and 0xff).toByte()
            header[offset + 1] = ((value shr 8) and 0xff).toByte()
        }
        str(0, "RIFF")
        u32(4, 36 + raw.size)
        str(8, "WAVE")
        str(12, "fmt ")
        u32(16, 16)
        u16(20, 1)
        u16(22, 1)
        u32(24, sampleRate)
        u32(28, sampleRate * 2)
        u16(32, 2)
        u16(34, 16)
        str(36, "data")
        u32(40, raw.size)
        file.writeBytes(header + raw)
    }
}

fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return digest.joinToString("") { byte -> "%02x".format(byte) }
}

fun ledgerCsv(rows: List<CallRecord>): String {
    val header = "id,started,number,name,stir,disposition,duration_ms,sha256,path,transcript"
    val lines = rows.map { row ->
        listOf(
            row.id,
            row.startedAt.toString(),
            row.number,
            row.displayName ?: "",
            row.stir,
            row.disposition,
            row.durationMs.toString(),
            row.sha256,
            row.nodePath,
            row.transcript,
        ).joinToString(",") { cell ->
            if (cell.any { it == ',' || it == '"' || it == '\n' }) "\"${cell.replace("\"", "\"\"")}\"" else cell
        }
    }
    return (listOf(header) + lines).joinToString("\n") + "\n"
}

fun ledgerJson(rows: List<CallRecord>): String {
    val body = rows.joinToString(",\n") { row ->
        """{"id":${json(row.id)},"number":${json(row.number)},"name":${json(row.displayName)},"stir":${json(row.stir)},"startedAt":${row.startedAt},"durationMs":${row.durationMs},"disposition":${json(row.disposition)},"sha256":${json(row.sha256)},"path":${json(row.nodePath)},"transcript":${json(row.transcript)}}"""
    }
    return "[\n$body\n]\n"
}

private fun json(value: String?): String {
    if (value == null) return "null"
    val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
    return "\"$escaped\""
}
