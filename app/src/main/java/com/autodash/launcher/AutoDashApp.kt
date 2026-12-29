package com.autodash.launcher

import android.app.Application
import org.osmdroid.config.Configuration
import java.io.File

class AutoDashApp : Application() {
    override fun onCreate() {
        super.onCreate()
        configureOsmdroid()
    }

    private fun configureOsmdroid() {
        val config = Configuration.getInstance()
        val prefs = getSharedPreferences("osmdroid_prefs", MODE_PRIVATE)
        config.load(this, prefs)

        // Required by OpenStreetMap tile usage policy
        config.userAgentValue = "AutoDashCarLauncher/1.0 (Android; Huawei-Tablet)"

        // Store map tiles in app-internal files/cache so zero legacy storage permissions are needed
        val basePath = File(filesDir, "osmdroid").apply { mkdirs() }
        val tileCache = File(cacheDir, "osmdroid_tiles").apply { mkdirs() }
        config.osmdroidBasePath = basePath
        config.osmdroidTileCache = tileCache
        config.tileFileSystemCacheMaxBytes = 250L * 1024L * 1024L // 250 MB cache
        config.tileFileSystemCacheTrimBytes = 200L * 1024L * 1024L
        config.tileDownloadThreads = 4
        config.tileFileSystemThreads = 4
    }
}
