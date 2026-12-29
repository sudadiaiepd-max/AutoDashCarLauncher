package com.autodash.launcher.data

import android.content.Context

class PrefsManager(context: Context) {
    private val prefs = context.getSharedPreferences("autodash_prefs", Context.MODE_PRIVATE)

    var nightMap: Boolean
        get() = prefs.getBoolean("night_map", true)
        set(value) = prefs.edit().putBoolean("night_map", value).apply()

    var headingUp: Boolean
        get() = prefs.getBoolean("heading_up", true)
        set(value) = prefs.edit().putBoolean("heading_up", value).apply()

    var voiceGuidance: Boolean
        get() = prefs.getBoolean("voice_guidance", true)
        set(value) = prefs.edit().putBoolean("voice_guidance", value).apply()

    var keepScreenOn: Boolean
        get() = prefs.getBoolean("keep_screen_on", true)
        set(value) = prefs.edit().putBoolean("keep_screen_on", value).apply()

    var simMode: Boolean
        get() = prefs.getBoolean("sim_mode", false)
        set(value) = prefs.edit().putBoolean("sim_mode", value).apply()

    fun saveHome(place: SavedPlace) {
        prefs.edit()
            .putString("home_label", place.label)
            .putString("home_lat", place.lat.toString())
            .putString("home_lon", place.lon.toString())
            .apply()
    }

    fun getHome(): SavedPlace? {
        val lat = prefs.getString("home_lat", null)?.toDoubleOrNull() ?: return null
        val lon = prefs.getString("home_lon", null)?.toDoubleOrNull() ?: return null
        val label = prefs.getString("home_label", "Rumah") ?: "Rumah"
        return SavedPlace(label, lat, lon)
    }

    fun saveWork(place: SavedPlace) {
        prefs.edit()
            .putString("work_label", place.label)
            .putString("work_lat", place.lat.toString())
            .putString("work_lon", place.lon.toString())
            .apply()
    }

    fun getWork(): SavedPlace? {
        val lat = prefs.getString("work_lat", null)?.toDoubleOrNull() ?: return null
        val lon = prefs.getString("work_lon", null)?.toDoubleOrNull() ?: return null
        val label = prefs.getString("work_label", "Kantor") ?: "Kantor"
        return SavedPlace(label, lat, lon)
    }

    fun getPinnedPackages(): List<String> {
        val raw = prefs.getString("pinned_packages", "") ?: ""
        return raw.split(",").filter { it.isNotBlank() }
    }

    fun togglePinnedPackage(pkg: String): Boolean {
        val current = getPinnedPackages().toMutableList()
        val added = if (current.contains(pkg)) {
            current.remove(pkg)
            false
        } else {
            if (current.size >= 6) current.removeAt(0)
            current.add(pkg)
            true
        }
        prefs.edit().putString("pinned_packages", current.joinToString(",")).apply()
        return added
    }
}
