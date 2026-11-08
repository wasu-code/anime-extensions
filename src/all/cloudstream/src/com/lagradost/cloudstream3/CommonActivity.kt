package com.lagradost.cloudstream3

import android.app.Activity
import android.util.Log

/** Incomplete dummy object */
object CommonActivity {
    val activity: Activity?
        get() {
            Log.w("CloudStream", "Extension accessed CommonActivity.getActivity()", Throwable("Access trace"))
            return null
        }
}