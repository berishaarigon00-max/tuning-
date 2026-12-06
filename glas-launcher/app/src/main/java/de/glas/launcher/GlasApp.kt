package de.glas.launcher

import android.app.Application

class GlasApp : Application() {
    override fun onCreate() { super.onCreate(); Look.load(this); Apps.init(this) }
}
