package com.local.ktv.player

import android.content.Context
import android.os.Build

object PlaybackDecoderSettings {
    private const val PREFERENCES = "playback_decoder"
    private const val KEY = "engine"

    /**
     * 老设备判定（继承 2.1.2 电视适配修复）：32 位 ARM 或 Android 7 以下。
     * 这类设备上 FFmpeg 原生库（libmedia3ext / libktvffmpeg）在原生层必崩，
     * Java 层无法捕获，表现为启动秒退或播放闪退，因此永远强制系统硬解。
     */
    fun isLegacyDevice(): Boolean =
        Build.VERSION.SDK_INT < 24 || Build.SUPPORTED_64_BIT_ABIS.isEmpty()

    fun load(context: Context): PlaybackDecoderMode {
        // 老设备无视存储的选项，杜绝任何加载 FFmpeg 原生库的路径。
        if (isLegacyDevice()) return PlaybackDecoderMode.SYSTEM
        val stored = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(KEY, null)
        return PlaybackDecoderMode.byName(stored) ?: PlaybackDecoderMode.AUTO
    }

    fun save(context: Context, mode: PlaybackDecoderMode) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putString(KEY, mode.name).apply()
    }
}
