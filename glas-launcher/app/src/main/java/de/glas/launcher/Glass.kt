package de.glas.launcher

import android.app.Activity
import android.view.WindowManager

/** Fenster mit unscharfem Hintergrund (Android 12+, auf Samsung unterstützt). */
object Glass {
    fun blurWindow(a: Activity, dim: Float) {
        a.window.setDecorFitsSystemWindows(false)
        val wm = a.getSystemService(WindowManager::class.java)
        if (wm.isCrossWindowBlurEnabled) {
            a.window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            a.window.attributes = a.window.attributes.apply { blurBehindRadius = 70.dp }
            a.window.setDimAmount(dim)
        } else a.window.setDimAmount(0.7f) // ohne Unschärfe stärker abdunkeln
        a.window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    }
}
