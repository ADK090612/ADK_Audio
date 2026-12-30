package com.adk.audio.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray

// Discard the old auto-start flag before the first read, including after package replacement.
internal object RemoveLegacyMix : androidx.datastore.core.DataMigration<Preferences> {
    private val obsolete = booleanPreferencesKey("mix_compatibility")
    override suspend fun shouldMigrate(currentData: Preferences) = obsolete in currentData
    override suspend fun migrate(currentData: Preferences) =
        currentData.toMutablePreferences().apply { remove(obsolete) }.toPreferences()
    override suspend fun cleanUp() = Unit
}

internal object RemoveRetiredTunings : androidx.datastore.core.DataMigration<Preferences> {
    private val key = stringSetPreferencesKey("earphone_tunings_v1")
    private fun retired(row: String) = row.split('|', limit = 3).getOrNull(1) in EarphoneCatalog.retiredModels
    override suspend fun shouldMigrate(currentData: Preferences) = currentData[key].orEmpty().any(::retired)
    override suspend fun migrate(currentData: Preferences) = currentData.toMutablePreferences().apply {
        this[key] = currentData[key].orEmpty().filterNot(::retired).toSet()
    }.toPreferences()
    override suspend fun cleanUp() = Unit
}

private val Context.store by preferencesDataStore("adk_settings_v1",
    produceMigrations = { listOf(RemoveLegacyMix, RemoveRetiredTunings) })

class LevelConverters {
    @TypeConverter fun encodeRoom(value: RoomSpec) = value.json().toString()
    @TypeConverter fun decodeRoom(value: String) = if (value.isEmpty()) RoomSpec() else RoomSpec.from(org.json.JSONObject(value))
    @TypeConverter fun encode(value: Levels): String = ProfileJson.encodeLevels(value).toString()
    @TypeConverter fun decode(text: String) = ProfileJson.decodeLevels(JSONArray(text))
}

@Dao
interface Profiles {
    @Query("SELECT * FROM profiles ORDER BY rowid")
    fun observe(): Flow<List<Profile>>
    @Query("SELECT * FROM eq_presets ORDER BY rowid DESC") fun observeEq(): Flow<List<EqPreset>>
    @Query("SELECT * FROM eq_presets ORDER BY rowid") suspend fun savedEq(): List<EqPreset>
    @Query("SELECT name FROM eq_presets") suspend fun eqNames(): List<String>
    @Insert suspend fun insertEq(preset: EqPreset)
    @Update suspend fun replaceEq(preset: EqPreset): Int
    @Query("DELETE FROM eq_presets WHERE name = :name") suspend fun deleteEq(name: String)
    @Query("DELETE FROM eq_presets") suspend fun clearEq()
    @Query("UPDATE eq_presets SET name = :next WHERE name = :old") suspend fun renameEq(old: String, next: String): Int

    @Transaction
    suspend fun saveEq(preset: EqPreset, oldName: String? = null) {
        val names = eqNames()
        require(names.none { it != oldName && it.equals(preset.name, true) })
        when {
            oldName == null -> {
                require(names.size < MAX_PROFILES)
                insertEq(preset)
            }
            oldName == preset.name -> check(replaceEq(preset) == 1)
            else -> check(renameEq(oldName, preset.name) == 1)
        }
    }

    @Transaction
    suspend fun restore(archive: ProfileArchive) {
        val names = eqNames().toMutableList()
        require(names.size + archive.presets.size <= MAX_PROFILES)
        val savedBase = archive.base
        val existing = find(BASE) ?: baseProfile
        // Never overwrite a customised local base. Keep a conflicting import as a named copy.
        val items = when {
            savedBase == null -> archive.profiles
            existing == baseProfile -> {
                upsert(savedBase.copy(id = BASE, name = ""))
                archive.profiles
            }
            savedBase.copy(id = BASE, name = "") == existing -> archive.profiles
            else -> archive.profiles + savedBase
        }
        if (items.isNotEmpty()) add(items)
        for (preset in archive.presets) {
            val unique = EqPreset.uniqueName(preset.name, names)
            insertEq(preset.copy(name = unique))
            names.add(unique)
        }
    }

    @Transaction
    suspend fun clearAll() {
        clearEq()
        clear()
    }

    @Upsert suspend fun upsert(profile: Profile)
    @Insert suspend fun insert(profiles: List<Profile>)
    @Query("DELETE FROM profiles WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM profiles") suspend fun clear()
    @Query("UPDATE profiles SET automatic = 0 WHERE deviceKey = :key")
    suspend fun unbind(key: String)
    @Query("SELECT COUNT(*) FROM profiles WHERE id != 'base'") suspend fun count(): Int
    @Query("SELECT * FROM profiles WHERE id = :id") suspend fun find(id: String): Profile?

    @Transaction
    suspend fun add(items: List<Profile>) {
        require(count() + items.size <= MAX_PROFILES)
        items.forEach { if (it.automatic) unbind(requireNotNull(it.deviceKey)) }
        insert(items)
    }

    @Transaction
    suspend fun modify(id: String, transform: (Profile) -> Profile) {
        val before = find(id) ?: if (id == BASE) baseProfile else return
        val after = transform(before)
        if (after == before) return
        if (after.automatic && (!before.automatic || before.deviceKey != after.deviceKey)) {
            unbind(requireNotNull(after.deviceKey))
        }
        upsert(after)
    }
}

@Database(entities = [Profile::class, EqPreset::class], version = 8, exportSchema = true)
@TypeConverters(LevelConverters::class)
abstract class AudioDatabase : RoomDatabase() {
    abstract fun profiles(): Profiles
}

private val preserveEq = object : androidx.room.migration.Migration(1, 2) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE profiles_v2 (
            id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, deviceName TEXT NOT NULL,
            deviceType INTEGER NOT NULL, deviceKey TEXT, automatic INTEGER NOT NULL,
            favorite INTEGER NOT NULL, codec TEXT NOT NULL, preampDb REAL NOT NULL,
            autoGain INTEGER NOT NULL, levels TEXT NOT NULL)""")
        db.execSQL("""INSERT INTO profiles_v2 SELECT id, name, deviceName, deviceType, deviceKey,
            automatic, favorite, codec, preampDb, autoGain, levels FROM profiles""")
        db.execSQL("DROP TABLE profiles")
        db.execSQL("ALTER TABLE profiles_v2 RENAME TO profiles")
    }
}

private val addVenues = object : androidx.room.migration.Migration(2, 3) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE profiles ADD COLUMN venueId TEXT NOT NULL DEFAULT 'vienna'")
        db.execSQL("ALTER TABLE profiles ADD COLUMN hallEnabled INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE profiles ADD COLUMN wet INTEGER NOT NULL DEFAULT 35")
    }
}

private val addStage = object : androidx.room.migration.Migration(3, 4) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE profiles ADD COLUMN spatial INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE profiles ADD COLUMN azimuth INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE profiles ADD COLUMN distanceCm INTEGER NOT NULL DEFAULT 150")
        db.execSQL("ALTER TABLE profiles ADD COLUMN amount INTEGER NOT NULL DEFAULT 60")
    }
}

private val addRoom = object : androidx.room.migration.Migration(4, 5) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE profiles ADD COLUMN customRoom INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE profiles ADD COLUMN room TEXT NOT NULL DEFAULT ''")
    }
}

internal val addEarphoneModel = object : androidx.room.migration.Migration(5, 6) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE profiles ADD COLUMN earphoneId TEXT")
    }
}

internal val addEqPresets = object : androidx.room.migration.Migration(6, 7) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE eq_presets (
            name TEXT NOT NULL PRIMARY KEY, levels TEXT NOT NULL, autoGain INTEGER NOT NULL,
            preampDb REAL NOT NULL, curveId TEXT)""")
    }
}

internal val retireUnavailableCurves = object : androidx.room.migration.Migration(7, 8) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        for ((id, name) in EarphoneCatalog.retiredModels) {
            // Saved presets already contain all ten absolute bands. Preserve
            // them verbatim as manual EQ instead of binding to a different mode.
            db.execSQL("UPDATE eq_presets SET curveId = NULL WHERE curveId = ?", arrayOf(id))
            db.execSQL("UPDATE profiles SET earphoneId = ? WHERE earphoneId = ?", arrayOf("custom:$name", id))
        }
    }
}

class AudioRepository(private val context: Context) {
    private val db = Room.databaseBuilder(context, AudioDatabase::class.java, "adk_audio.db")
        .addMigrations(preserveEq, addVenues, addStage, addRoom, addEarphoneModel, addEqPresets,
            retireUnavailableCurves).build()
    val profiles = db.profiles()
    val eqPresets = profiles.observeEq()
    val all = profiles.observe().map { list ->
        listOf(list.find { it.id == BASE } ?: baseProfile) + list.filterNot { it.id == BASE }
    }
    private val enabled = booleanPreferencesKey("enabled")
    private val background = booleanPreferencesKey("background")
    private val boot = booleanPreferencesKey("boot")
    private val auto = booleanPreferencesKey("auto")
    private val visualizerAsked = booleanPreferencesKey("visualizerAsked")
    private val visualize = booleanPreferencesKey("visualize")
    private val theme = stringPreferencesKey("theme")
    private val language = stringPreferencesKey("language")
    private val default = stringPreferencesKey("default")
    private val selected = stringPreferencesKey("selected")
    private val hallApps = stringSetPreferencesKey("hall_apps")
    private val spatialApps = stringSetPreferencesKey("spatial_apps")
    private val curves = stringSetPreferencesKey("earphone_tunings_v1")

    private fun read(p: Preferences) = Settings(
        enabled = p[enabled] ?: false, background = p[background] ?: true,
        boot = p[boot] ?: true, automatic = p[auto] ?: true,
        visualizerAsked = p[visualizerAsked] ?: false, visualize = p[visualize] ?: true,
        theme = Theme.entries.find { it.name == p[theme] } ?: Theme.SYSTEM,
        language = Language.stored(p[language]),
        defaultId = p[default] ?: BASE, selectedId = p[selected] ?: BASE,
        hallApps = p[hallApps], spatialApps = p[spatialApps],
        earphones = p[curves].orEmpty().mapNotNull(EarphoneTuning::decode).toMap()
    )

    val settings = context.store.data.map(::read)
    suspend fun change(block: (Settings) -> Settings) {
        context.store.edit { p ->
            val before = read(p)
            val next = block(before)
            if (next.earphones != before.earphones) {
                require(next.earphones.size <= MAX_PROFILES)
                p[curves] = next.earphones.map { (key, tuning) -> tuning.encode(key) }.toSet()
            }
            if (next.hallApps == null) p.remove(hallApps) else p[hallApps] = next.hallApps
            if (next.spatialApps == null) p.remove(spatialApps) else p[spatialApps] = next.spatialApps
            p[enabled] = next.enabled
            p[background] = next.background
            p[boot] = next.boot
            p[auto] = next.automatic
            p[visualizerAsked] = next.visualizerAsked
            p[visualize] = next.visualize
            p[theme] = next.theme.name
            p[language] = next.language.name
            p[default] = next.defaultId
            p[selected] = next.selectedId
        }
    }
    suspend fun reset() {
        context.store.edit { prefs ->
            val asked = prefs[visualizerAsked] == true
            prefs.clear()
            prefs[visualizerAsked] = asked
        }
        profiles.clearAll()
    }
}
