package com.local.ktv

import android.app.Application
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class KtvApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        instanceRef = this
        installCrashCapture()
        // 启动期初始化逐项兜底：任何一项失败都写进崩溃日志继续运行，避免点歌机上"秒退"。
        runCatching { IgebaAccount.initialize(this) }
            .onFailure { Log.e(TAG, "IgebaAccount 初始化失败", it); appendCrashLog("IgebaAccount init", it) }
        runCatching { PersonalMediaStore.init(this) }
            .onFailure { Log.e(TAG, "PersonalMediaStore 初始化失败", it); appendCrashLog("PersonalMediaStore init", it) }
        runCatching { CatalogAssets.init(this) }
            .onFailure { Log.e(TAG, "CatalogAssets 初始化失败", it); appendCrashLog("CatalogAssets init", it) }
        Log.i(TAG, "KTV application initialized without native services")
    }

    /**
     * 未捕获异常写盘：优先写到共享目录 /storage/emulated/0/MaidongKTV/crash-log.txt，
     * 再兜底应用外部私有目录与内部目录。真机"秒退"时可用文件管理器直接取出日志定位原因。
     */
    private fun installCrashCapture() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { appendCrashLog(this, "uncaught on ${thread.name}", throwable) }
            // 崩溃吐司：主线程死亡后 Toast 仍能显示约3.5秒（系统服务渲染），
            // 让无 adb 的电视直接在屏幕上看到异常位置（继承2.1.2诊断方法论）。
            runCatching {
                if (thread == android.os.Looper.getMainLooper().thread) {
                    val frame = throwable.stackTrace.firstOrNull()
                    val where = frame?.let { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" } ?: "?"
                    android.widget.Toast.makeText(
                        this, "麦动异常：${throwable.javaClass.simpleName} @ $where", android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun appendCrashLog(section: String, throwable: Throwable) =
        appendCrashLog(this, section, throwable)

    companion object {
        private const val TAG = "KtvApplication"

        /** 供各组件记录非致命启动/运行故障：写入崩溃日志文件，不中断执行。 */
        @JvmStatic
        fun recordFailure(section: String, throwable: Throwable) =
            runCatching { appendCrashLog(instanceRef, section, throwable) }

        lateinit var instanceRef: KtvApplication
            private set

        @JvmStatic
        fun getInstance(): KtvApplication = instanceRef

        private fun appendCrashLog(context: Application, section: String, throwable: Throwable) {
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            val text = buildString {
                append("==== [").append(stamp).append("] ").append(section).append(" ====\n")
                append("app=").append(BuildConfig.VERSION_NAME)
                    .append(" device=Android ").append(Build.VERSION.RELEASE)
                    .append(" model=").append(Build.MODEL).append('\n')
                append(throwable.stackTraceToString())
                var cause = throwable.cause
                while (cause != null) {
                    append("Caused by: ").append(cause.stackTraceToString())
                    cause = cause.cause
                }
                append('\n')
            }
            // 多个候选位置逐一尝试，任何一个可写即成功；自身绝不抛出。
            val targets = mutableListOf<File>()
            runCatching { File(AppPaths.ROOT_PATH).apply { mkdirs() } }.getOrNull()
                ?.let { targets.add(File(it, "crash-log.txt")) }
            context.getExternalFilesDir(null)?.let { targets.add(File(it, "crash-log.txt")) }
            targets.add(File(context.filesDir, "crash-log.txt"))
            for (target in targets) {
                val ok = runCatching {
                    target.parentFile?.mkdirs()
                    target.appendText(text)
                }.isSuccess
                if (ok) break
            }
            Log.e(TAG, text)
        }
    }
}
