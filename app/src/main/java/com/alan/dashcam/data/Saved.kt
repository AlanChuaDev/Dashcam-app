package com.alan.dashcam.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow

/** 已经下载到手机的视频（用记录仪里的原文件名记录，例如 FILE261127-164844-003543.MP4） */
object Saved {
    private var prefs: SharedPreferences? = null
    val names = MutableStateFlow<Set<String>>(emptySet())

    @Synchronized
    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences("saved", Context.MODE_PRIVATE)
        prefs = p
        names.value = p.getStringSet("names", emptySet())?.toSet() ?: emptySet()
    }

    @Synchronized
    fun replace(all: Set<String>) {
        names.value = all
        prefs?.edit()?.putStringSet("names", all)?.apply()
    }

    @Synchronized
    fun add(n: String) = replace(names.value + n)

    @Synchronized
    fun remove(n: String) = replace(names.value - n)
}
