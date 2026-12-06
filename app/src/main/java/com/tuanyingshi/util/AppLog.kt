package com.tuanyingshi.util

import android.content.Context
import android.os.Environment
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 日志分类：播放器异常 / 资源加载·搜索·播放 / App 自身异常。 */
enum class AppLogCategory(val label: String) {
    PLAYER("播放器"),
    RESOURCE("资源"),
    APP("应用"),
}

enum class AppLogLevel(val label: String) { D("D"), I("I"), W("W"), E("E") }

/** 一条已落盘的日志（供设置页展示 / 筛选）。 */
data class AppLogEntry(
    val time: String,
    val level: String,
    val category: String,
    val tag: String,
    val message: String,
) {
    fun raw(): String = "$time $level [$category] $tag: $message"
}

/**
 * APP 日志：写入应用私有目录 `filesDir/app_logs/app_log_yyyy-MM-dd.txt`，进程被杀或崩溃后仍可查看。
 *
 * - 覆盖三类：播放器异常、资源加载/搜索/播放事件、App 自身异常（含未捕获崩溃）。
 * - 按天分文件、保留最近 7 天；单个文件超过 2MB 时滚动出 `.1.txt` 备份。
 * - 内存中攒够 32 行或遇到 ERROR 立即落盘；崩溃回调里同步 flush，保证日志不丢。
 * - 与「调试模式」的内存日志（[DebugLogCollector]）互不影响：本日志默认常开、可持久化。
 */
object AppLog {
    private const val DIR_NAME = "app_logs"
    private const val FILE_PREFIX = "app_log_"
    private const val KEEP_DAYS = 7
    private const val MAX_FILE_BYTES = 2L * 1024 * 1024
    private const val FLUSH_LINES = 32
    private const val SEP = "|"

    private val lock = Any()
    private val buffer = ArrayList<String>(FLUSH_LINES)
    private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Volatile
    private var dir: File? = null

    @Volatile
    private var crashHandlerInstalled = false

    /** 在 Application.onCreate 中调用：准备目录 + 挂全局未捕获异常钩子。 */
    fun init(context: Context) {
        synchronized(lock) {
            dir = File(context.filesDir, DIR_NAME).apply { runCatching { mkdirs() } }
        }
        if (!crashHandlerInstalled) {
            crashHandlerInstalled = true
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                runCatching { recordCrash(thread, error) }
                if (previous != null) {
                    previous.uncaughtException(thread, error)
                } else {
                    android.os.Process.killProcess(android.os.Process.myPid())
                }
            }
        }
        i(AppLogCategory.APP, "AppLog", "APP 启动，日志功能已就绪")
        runCatching { prune() }
    }

    fun d(category: AppLogCategory, tag: String, message: String) =
        writeInternal(AppLogLevel.D, category, tag, message, null)

    fun i(category: AppLogCategory, tag: String, message: String) =
        writeInternal(AppLogLevel.I, category, tag, message, null)

    fun w(category: AppLogCategory, tag: String, message: String) =
        writeInternal(AppLogLevel.W, category, tag, message, null)

    fun e(category: AppLogCategory, tag: String, message: String, throwable: Throwable? = null) =
        writeInternal(AppLogLevel.E, category, tag, message, throwable)

    /** 把项目里通用的 `.log(tag)` 调用接入本日志，按 tag 粗分分类。 */
    fun fromLegacy(tag: String, message: String, throwable: Throwable?) {
        val category = when {
            tag.contains("player", true) || tag.contains("video", true) || tag.contains("exo", true) ->
                AppLogCategory.PLAYER
            tag.contains("source", true) || tag.contains("api", true) || tag.contains("search", true) ||
                tag.contains("download", true) || tag.contains("rule", true) || tag.contains("html", true) ->
                AppLogCategory.RESOURCE
            else -> AppLogCategory.APP
        }
        writeInternal(
            if (throwable != null) AppLogLevel.E else AppLogLevel.D,
            category, tag, message, throwable,
        )
    }

    private fun writeInternal(
        level: AppLogLevel,
        category: AppLogCategory,
        tag: String,
        message: String,
        throwable: Throwable?,
        force: Boolean = false,
    ) {
        if (!force && !AppLogPrefs.isEnabled()) return
        val line = buildLine(level, category, tag, message, throwable)
        synchronized(lock) {
            val target = dir ?: return
            buffer.add(line)
            if (level == AppLogLevel.E || buffer.size >= FLUSH_LINES) flushLocked(target)
        }
    }

    private fun recordCrash(thread: Thread, error: Throwable) {
        val stack = error.stackTraceToString().lineSequence().take(25).joinToString(" / ")
        val message = "未捕获异常 thread=${thread.name} ${error.javaClass.name}: ${error.message} | $stack"
        val line = buildLine(AppLogLevel.E, AppLogCategory.APP, "Crash", message, null)
        synchronized(lock) {
            val target = dir ?: return
            buffer.add(line)
            flushLocked(target)
        }
    }

    private fun buildLine(
        level: AppLogLevel,
        category: AppLogCategory,
        tag: String,
        message: String,
        throwable: Throwable?,
    ): String {
        val stamp = dayFmt.format(Date()) + " " + timeFmt.format(Date())
        val full = buildString {
            append(message)
            if (throwable != null) {
                append(" | ")
                append(throwable.stackTraceToString().lineSequence().take(12).joinToString(" / "))
            }
        }
        val clean = full.replace('\r', ' ').replace('\n', ' ').replace('|', ' ').take(2000)
        return listOf(stamp, level.label, category.label, tag, clean).joinToString(SEP)
    }

    /** 立刻把内存缓冲写入磁盘（崩溃 / 导出前调用）。 */
    fun flush() {
        synchronized(lock) { dir?.let { flushLocked(it) } }
    }

    private fun flushLocked(target: File) {
        if (buffer.isEmpty()) return
        runCatching {
            val day = dayFmt.format(Date())
            val file = File(target, "$FILE_PREFIX$day.txt")
            if (file.exists() && file.length() > MAX_FILE_BYTES) {
                val backup = File(target, "$FILE_PREFIX$day.1.txt")
                runCatching { if (backup.exists()) backup.delete(); file.renameTo(backup) }
            }
            file.appendText(buffer.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
        }
        buffer.clear()
    }

    private fun prune() {
        val target = dir ?: return
        val keepFrom = dayFmt.format(Date(System.currentTimeMillis() - KEEP_DAYS * 86_400_000L))
        target.listFiles()?.filter { it.name.startsWith(FILE_PREFIX) }?.forEach { file ->
            val day = file.name.removePrefix(FILE_PREFIX).substringBefore(".")
            if (day < keepFrom) runCatching { file.delete() }
        }
    }

    /** 读取日志；limit > 0 时只返回最后 limit 条。 */
    fun readEntries(limit: Int = 800): List<AppLogEntry> {
        val target = dir ?: return emptyList()
        val files = target.listFiles()
            ?.filter { it.name.startsWith(FILE_PREFIX) && it.name.endsWith(".txt") }
            ?.sortedBy { it.name } ?: return emptyList()
        val out = ArrayList<AppLogEntry>()
        for (file in files) {
            runCatching {
                file.forEachLine(Charsets.UTF_8) { line ->
                    val parts = line.split(SEP, limit = 5)
                    if (parts.size == 5) {
                        out.add(AppLogEntry(parts[0], parts[1], parts[2], parts[3], parts[4]))
                    }
                }
            }
        }
        return if (limit > 0 && out.size > limit) out.subList(out.size - limit, out.size).toList() else out
    }

    /** 导出为一个 txt 文件（应用私有 Download 目录，已由 FileProvider 覆盖）。 */
    fun exportFile(context: Context): File? = runCatching {
        flush()
        val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.cacheDir
        base.mkdirs()
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val out = File(base, "tuanyingshi_app_log_$ts.txt")
        out.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write("团影视 APP 日志导出 @ $ts\n")
            readEntries(0).forEach { writer.write(it.raw() + "\n") }
        }
        out
    }.getOrNull()

    /** 清空全部日志文件与内存缓冲。 */
    fun clear() {
        synchronized(lock) {
            buffer.clear()
            dir?.listFiles()?.filter { it.name.startsWith(FILE_PREFIX) }?.forEach {
                runCatching { it.delete() }
            }
        }
    }
}
