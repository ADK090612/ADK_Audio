package com.adk.audio.platform

import com.adk.audio.data.Profile
import com.adk.audio.data.Settings

/** Resolve only on a new session or changed selection. Never persist playback identities. */
internal class AppEffects(private val packages: (Int) -> List<String>) {
    private var session: Session? = null
    private var owner: String? = null

    fun filter(profile: Profile, target: Session, prefs: Settings?): Profile {
        if (target.local || target.id <= 0 || prefs == null ||
            (prefs.spatialApps == null && prefs.hallApps == null)) return profile
        if (session != target) {
            session = target
            val uid = target.uid
            owner = if (uid == null) target.owner.takeIf { it.isNotBlank() }
            else {
                val names = packages(uid)
                if (target.owner.isNotBlank()) target.owner.takeIf { it in names }
                else names.singleOrNull()
            }
        }
        fun allowed(apps: Set<String>?) = apps == null || owner?.let { it in apps } == true
        val room = profile.hallEnabled && allowed(prefs.hallApps)
        val spatial = profile.spatial && allowed(prefs.spatialApps)
        return if (room == profile.hallEnabled && spatial == profile.spatial) profile
            else profile.copy(hallEnabled = room, spatial = spatial)
    }
}
