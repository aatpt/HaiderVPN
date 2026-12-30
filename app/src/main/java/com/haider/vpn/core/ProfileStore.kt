package com.haider.vpn.core

import android.content.Context
import org.json.JSONArray

class ProfileStore(context: Context) {
    private val prefs = context.getSharedPreferences("haider_vpn_store", Context.MODE_PRIVATE)

    fun getAll(): MutableList<VpnProfile> {
        val raw = prefs.getString("profiles", "[]") ?: "[]"
        val out = mutableListOf<VpnProfile>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val p = VpnProfile.fromJson(arr.getJSONObject(i))
                if (p != null) out.add(p)
            }
        } catch (_: Exception) {}
        return out
    }

    fun getActive(): VpnProfile? {
        val all = getAll()
        if (all.isEmpty()) return null
        val activeId = prefs.getString("active_id", null)
        return all.firstOrNull { it.id == activeId } ?: all.first()
    }

    fun saveAndSelect(profile: VpnProfile): VpnProfile {
        val all = getAll()
        val byId = all.indexOfFirst { it.id == profile.id }
        val saved = if (byId >= 0) {
            all[byId] = profile
            profile
        } else {
            val byDup = all.indexOfFirst {
                it.uuid == profile.uuid && it.server == profile.server && it.port == profile.port && it.network == profile.network
            }
            if (byDup >= 0) {
                val merged = profile.copy(id = all[byDup].id)
                all[byDup] = merged
                merged
            } else {
                all.add(0, profile)
                profile
            }
        }
        persist(all, saved.id)
        return saved
    }

    fun insertNewAndSelect(profile: VpnProfile): VpnProfile {
        val all = getAll()
        all.add(0, profile)
        persist(all, profile.id)
        return profile
    }

    fun select(id: String) {
        prefs.edit().putString("active_id", id).apply()
    }

    fun delete(id: String) {
        val all = getAll()
        all.removeAll { it.id == id }
        val nextActive = all.firstOrNull()?.id
        persist(all, nextActive)
    }

    private fun persist(list: List<VpnProfile>, activeId: String?) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit()
            .putString("profiles", arr.toString())
            .putString("active_id", activeId)
            .apply()
    }
}
