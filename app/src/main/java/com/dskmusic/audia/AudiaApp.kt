package com.dskmusic.audia

import android.app.Application
import com.dskmusic.audia.ai.Catalog
import com.dskmusic.audia.models.ModelManager
import com.dskmusic.audia.settings.Prefs

class AudiaApp : Application() {
    companion object {
        lateinit var prefs: Prefs
        lateinit var models: ModelManager
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        models = ModelManager(this, Catalog.load(this), prefs)
    }

    /** Libera los modelos cargados si el sistema necesita memoria. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW && !com.dskmusic.audia.ai.Ort.keepAlive) com.dskmusic.audia.ai.Ort.releaseAll()
    }
}
