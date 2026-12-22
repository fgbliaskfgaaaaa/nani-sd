package com.example.sdcardmanager

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException

/** اندازه و زمان تغییر؛ مقدار -1 یعنی نامشخص. */
data class Stat(val size: Long, val lastModified: Long)

/** انتزاع فایل‌سیستم تا منطق کپی بدون اندروید هم قابل تست باشد. */
interface Node {
    val name: String
    val isDirectory: Boolean
    val mimeType: String
    /** در صورت خطا باید استثنا بدهد؛ هرگز لیست خالیِ دروغین برنگرداند. */
    fun children(): List<Node>
    fun stat(): Stat
    fun createDirectory(name: String): Node
    fun createFile(mimeType: String, name: String): Node
    fun openInput(): InputStream
    fun openOutput(): OutputStream
    fun delete(): Boolean
}

data class Result(
    val copied: Int,
    val skipped: Int,
    /** فقط در انتقال: فایل‌هایی که در مبدأ باقی ماندند. */
    val keptInSource: Int
)

class CopyEngine(
    private val checkCancelled: () -> Unit = {},
    private val onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }
) {
    private class Dir(val node: Node, val files: List<Pair<Node, Stat>>, val dirs: List<Dir>)

    private var done = 0L
    private var total = 0L
    private var copied = 0
    private var skipped = 0

    fun run(source: Node, target: Node, move: Boolean, reuseIdentical: Boolean): Result {
        done = 0; total = 0; copied = 0; skipped = 0
        // اول کل مبدأ خوانده می‌شود: پیشرفت دقیق است و مقصدِ تودرتو باعث حلقه بی‌پایان نمی‌شود.
        val plan = scan(source)
        copy(plan, target, move, reuseIdentical)
        // حذف فقط پس از کپی موفقِ همه فایل‌ها
        val kept = if (move) deleteCopied(plan) else 0
        return Result(copied, skipped, kept)
    }

    private fun scan(node: Node): Dir {
        checkCancelled()
        val files = mutableListOf<Pair<Node, Stat>>()
        val dirs = mutableListOf<Dir>()
        for (child in node.children()) {
            if (child.isDirectory) {
                dirs += scan(child)
            } else {
                val stat = child.stat()
                total += stat.size.coerceAtLeast(0)
                files += child to stat
            }
        }
        return Dir(node, files, dirs)
    }

    private fun copy(dir: Dir, target: Node, verify: Boolean, reuseIdentical: Boolean) {
        checkCancelled()
        // FAT32/exFAT به بزرگی و کوچکی حروف حساس نیست
        val existing = HashMap<String, Node>()
        target.children().forEach { existing[it.name.lowercase()] = it }

        for ((file, stat) in dir.files) {
            checkCancelled()
            val old = existing[file.name.lowercase()]
            if (reuseIdentical && old != null && !old.isDirectory && identical(file, stat, old)) {
                skipped++
                advance(stat.size)
                continue
            }
            val out = target.createFile(file.mimeType, freeName(file.name, existing.keys, false))
            existing[out.name.lowercase()] = out
            copyFile(file, stat, out, verify)
            copied++
        }

        for (sub in dir.dirs) {
            val old = existing[sub.node.name.lowercase()]
            val out = if (old != null && old.isDirectory) old else {
                target.createDirectory(freeName(sub.node.name, existing.keys, true))
            }
            existing[out.name.lowercase()] = out
            copy(sub, out, verify, reuseIdentical)
        }
    }

    private fun freeName(name: String, taken: Set<String>, directory: Boolean): String {
        if (name.lowercase() !in taken) return name
        val dot = if (directory) -1 else name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while ("$base ($i)$ext".lowercase() in taken) i++
        return "$base ($i)$ext"
    }

    private fun copyFile(source: Node, stat: Stat, out: Node, verify: Boolean) {
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            source.openInput().use { input ->
                out.openOutput().use { output ->
                    val buffer = ByteArray(BUFFER)
                    while (true) {
                        checkCancelled()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        written += n
                        advance(n.toLong())
                    }
                }
            }
            if (stat.size >= 0 && written != stat.size) {
                throw IOException("کپی ناقص ماند: ${source.name}")
            }
            if (verify && !digest.digest().contentEquals(hash(out))) {
                throw IOException("فایل کپی‌شده با اصل یکسان نیست: ${source.name}")
            }
        } catch (e: Throwable) {
            // فایل نیمه‌کاره نباید روی کارت بماند
            runCatching { out.delete() }
            if (e is CancellationException) throw e
            throw IOException("خطا در کپی «${source.name}»: ${e.message}", e)
        }
    }

    private fun identical(source: Node, stat: Stat, other: Node): Boolean =
        stat.size >= 0 && other.stat().size == stat.size && hash(source).contentEquals(hash(other))

    private fun hash(node: Node): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        node.openInput().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                checkCancelled()
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest()
    }

    private fun advance(bytes: Long) {
        done += bytes.coerceAtLeast(0)
        onProgress(done, total)
    }

    /** فقط همان فایل‌هایی که کپی شده‌اند و از آن زمان تغییر نکرده‌اند حذف می‌شوند. */
    private fun deleteCopied(dir: Dir): Int {
        var kept = 0
        for (sub in dir.dirs) {
            kept += deleteCopied(sub)
            // حذف پوشه بازگشتی است؛ فقط وقتی مطمئنیم خالی است
            runCatching { if (sub.node.children().isEmpty()) sub.node.delete() }
        }
        for ((file, stat) in dir.files) {
            val deleted = runCatching { file.stat() == stat && file.delete() }.getOrDefault(false)
            if (!deleted) kept++
        }
        return kept
    }

    private companion object {
        const val BUFFER = 256 * 1024
    }
}
