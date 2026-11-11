package com.local.ktv

import android.os.Environment
import java.io.File

/** The only external-storage namespace used by the fresh Maidong KTV app. */
object AppPaths {
    /**
     * 运行时解析的存储根目录。
     *
     * 部分电视 ROM（如 TCL TV+OS）没有 /storage/emulated/0，标准共享存储实际挂在
     * /storage/sdcard0（fuse）等路径。原先硬编码 emulated 路径导致这类设备曲库
     * 初始化必然失败。现在按候选顺序探测：标准 API 路径优先（普通设备行为不变，
     * 仍是 Environment.getExternalStorageDirectory()），失败后逐个尝试电视 ROM
     * 常见真实挂载点，选第一个"存在且可写"的；全部失败则回退应用私有目录，
     * 保证应用可用而不是停在曲库初始化失败页。
     */
    val ROOT_PATH: String = resolveRoot()
    val VIDEO_PATH = "$ROOT_PATH/video"

    val root = File(ROOT_PATH)
    val stateFile = File(root, "state.json")
    val songsDir = File(root, "songs")
    val importDir = File(root, "import")
    val catalogFile = File(root, "catalog.json")
    val recordsDir = File(root, "records")
    val moviesDir = File(root, "movies")
    val appsDir = File(root, "apps")
    val backupDir = File(root, "backup")
    val databaseDir = File(root, "database")
    val databaseFile = File(databaseDir, "igeba_catalog.db")
    val singerPortraitFile = File(databaseDir, "singer_portraits.db")
    val igebaSessionFile = File(root, "igeba_session.json")
    val videoDir = File(VIDEO_PATH)
    val cloudSongsDir = File(videoDir, "cloud-song")

    /** 探测 base 目录下能否创建并写入 MaidongKTV；成功返回该根目录，失败返回 null。 */
    private fun writableRoot(base: File?): File? {
        if (base == null) return null
        return runCatching {
            val dir = base.canonicalFile
            if (!dir.isDirectory || !dir.canWrite()) return@runCatching null
            val home = File(dir, "MaidongKTV")
            if (!home.isDirectory && !home.mkdirs()) return@runCatching null
            val probe = File(home, ".writable-probe")
            if ((probe.exists() || probe.createNewFile()) && probe.delete()) home else null
        }.getOrNull()
    }

    private fun resolveRoot(): String {
        val candidates = mutableListOf<File?>()
        runCatching { System.getenv("EXTERNAL_STORAGE")?.takeIf { it.isNotBlank() }?.let { candidates.add(File(it)) } }
        runCatching { candidates.add(Environment.getExternalStorageDirectory()) }
        candidates.add(File("/storage/emulated/0"))
        candidates.add(File("/sdcard"))
        candidates.add(File("/storage/sdcard0"))
        candidates.add(File("/storage/sdcard1"))
        runCatching {
            File("/storage/external_storage").listFiles()?.filter { it.isDirectory }?.forEach { candidates.add(it) }
        }
        candidates.forEach { candidate ->
            writableRoot(candidate)?.let { return it.absolutePath }
        }
        // 兜底：应用私有 files 目录（安装时系统已创建 /data/data/<包名>，自身 uid 恒可写）。
        val pkg = runCatching {
            File("/proc/self/cmdline").readBytes().toString(Charsets.ISO_8859_1)
                .substringBefore('\u0000').trim()
        }.getOrNull().orEmpty()
        val dataDir = if (pkg.startsWith("com.local.ktv")) File("/data/data/$pkg/files/MaidongKTV") else null
        (writableRoot(dataDir) ?: dataDir)?.let { return it.absolutePath }
        return "/data/data/com.local.ktv/files/MaidongKTV"
    }

    fun ensureDirectories() {
        listOf(root, songsDir, importDir, recordsDir, moviesDir, appsDir, backupDir,
            databaseDir, videoDir, cloudSongsDir).forEach {
            check(it.exists() || it.mkdirs()) { "Cannot create ${it.absolutePath}" }
        }
    }

}
