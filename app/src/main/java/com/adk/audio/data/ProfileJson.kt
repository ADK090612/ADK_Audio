package com.adk.audio.data

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.InputStream

data class ProfileArchive(val profiles: List<Profile>, val presets: List<EqPreset>,
    val base: Profile? = null)

object ProfileJson {
    // 100 legacy 128-band profiles with room data plus 100 named EQs can exceed 512 KiB.
    const val MAX_BYTES = 1024 * 1024

    fun read(input: InputStream): String {
        val data = ByteArray(MAX_BYTES + 1)
        var n = 0
        while (n < data.size) {
            val count = input.read(data, n, data.size - n)
            if (count < 0) break
            require(count > 0)
            n += count
        }
        require(n in 1..MAX_BYTES)
        return data.decodeToString(0, n, throwOnInvalidSequence = true)
    }

    fun encodeLevels(levels: Levels) = JSONArray().apply {
        levels.byFrequency.toSortedMap().forEach { (frequency, gain) ->
            put(JSONObject().put("mHz", frequency).put("mB", gain))
        }
    }

    private fun JSONObject.int(key: String, range: IntRange): Int {
        val number = get(key)
        require(number is Int && number in range)
        return number
    }

    fun decodeLevels(array: JSONArray): Levels {
        require(array.length() <= 128)
        val map = mutableMapOf<Int, Int>()
        for (i in 0 until array.length()) {
            val pair = array.getJSONObject(i)
            val frequency = pair.int("mHz", 1..192_000_000)
            require(map.put(frequency, pair.int("mB", -32768..32767)) == null)
        }
        return Levels(map)
    }

    // Exclude device identifiers, route bindings and activation flags from portable files.
    fun encode(profiles: List<Profile>, presets: List<EqPreset> = emptyList(), baseName: String = BASE): String {
        val array = JSONArray()
        val root = JSONObject().put("version", 1).put("profiles", array)
        for (p in profiles) {
            if (p == baseProfile) continue
            val item = JSONObject().put("name", if (p.id == BASE) baseName else p.name).put("favorite", p.favorite)
                .put("earphoneId", p.earphoneId)
                .put("codec", p.codec.name).put("preamp", p.preampDb.toDouble()).put("autoGain", p.autoGain)
                
                .put("spatial",p.spatial).put("azimuth",p.azimuth).put("distanceCm",p.distanceCm)
                .put("amount",p.amount).put("hall", p.hallEnabled).put("venueId", p.venueId).put("wet", p.wet)
                .put("customRoom",p.customRoom).put("room",p.room.json())
                .put("bands", encodeLevels(p.levels))
            if (p.id == BASE) root.put("base", item) else array.put(item)
        }
        if (presets.isNotEmpty()) {
            val eqs = JSONArray()
            for (eq in presets) eqs.put(JSONObject().put("name", eq.name).put("curve", eq.curveId)
                .put("preamp", eq.preampDb.toDouble()).put("autoGain", eq.autoGain)
                .put("bands", encodeLevels(eq.levels)))
            root.put("eqPresets", eqs)
        }
        return root.toString()
    }

    fun decode(text: String): List<Profile> = archive(text).profiles

    fun archive(text: String): ProfileArchive {
        require(text.length <= MAX_BYTES && '\u0000' !in text)
        val tokens = JSONTokener(text)
        val root = tokens.nextValue() as JSONObject
        require(tokens.nextClean() == '\u0000')
        root.int("version", 1..1)
        val array = root.getJSONArray("profiles")
        val eqs = if (root.has("eqPresets")) root.getJSONArray("eqPresets") else JSONArray()
        require(array.length() <= MAX_PROFILES && eqs.length() <= MAX_PROFILES)
        require(array.length() + eqs.length() > 0 || root.has("base"))
        val presets = List(eqs.length()) { i ->
            val item = eqs.getJSONObject(i)
            EqPreset(item.get("name") as String, decodeLevels(item.getJSONArray("bands")),
                item.get("autoGain") as Boolean, (item.get("preamp") as Number).toFloat(),
                if (item.isNull("curve")) null else (item.get("curve") as String)
                    .takeUnless { it in EarphoneCatalog.retiredModels })
        }
        fun profile(item: JSONObject): Profile {
            val name = (item.get("name") as String).trim()
            require(name.length in 1..48 && name.none { it.isISOControl() })
            return Profile(name = name, favorite = item.get("favorite") as Boolean,
                earphoneId = item.optString("earphoneId").let { id ->
                    EarphoneCatalog.retiredModels[id]?.let { "custom:$it" } ?: id
                }.takeIf { EarphoneCatalog.find(it) != null ||
                    (it.startsWith("custom:") && it.length in 8..55 && it.none(Char::isISOControl)) },
                codec = RenderHint.valueOf(item.get("codec") as String),
                preampDb = (item.get("preamp") as Number).toFloat().also { require(it in -24f..6f) },
                autoGain = item.get("autoGain") as Boolean, 
                spatial = if (item.has("spatial")) item.get("spatial") as Boolean else false,
                azimuth = if (item.has("azimuth")) item.int("azimuth",-60..60) else 0,
                distanceCm = if (item.has("distanceCm")) item.int("distanceCm",100..300) else 150,
                amount = if (item.has("amount")) item.int("amount",0..100) else 60,
                hallEnabled = if (item.has("hall")) item.get("hall") as Boolean else false,
                venueId = if (item.has("venueId")) requireNotNull(Venue.find(item.get("venueId") as String)).key
                    else Venue.VIENNA.key,
                wet = if (item.has("wet")) item.int("wet", 0..100) else 35,
                customRoom = if (item.has("customRoom")) item.get("customRoom") as Boolean else false,
                room = if (item.has("room")) RoomSpec.from(item.getJSONObject("room")) else RoomSpec(),
                levels = decodeLevels(item.getJSONArray("bands")))
        }
        val profiles = List(array.length()) { profile(array.getJSONObject(it)) }
        val base = if (root.has("base")) profile(root.getJSONObject("base")) else null
        return ProfileArchive(profiles, presets, base)
    }
}
