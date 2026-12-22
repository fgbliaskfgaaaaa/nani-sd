package com.example.sdcardmanager

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class FileNode(
    private val file: File,
    private val onChanged: (File) -> Unit = {}
) : Node {
    override val name: String get() = file.name
    override val isDirectory: Boolean get() = file.isDirectory
    override val mimeType = "application/octet-stream"

    private fun wrap(child: File) = FileNode(child, onChanged)

    override fun children(): List<Node> =
        file.listFiles()?.map(::wrap) ?: throw IOException("خواندن پوشه ناموفق بود: ${file.path}")

    override fun stat(): Stat {
        if (!file.exists()) throw IOException("فایل پیدا نشد: ${file.path}")
        return Stat(file.length(), file.lastModified())
    }

    override fun createDirectory(name: String): Node {
        val dir = File(file, name)
        if (!dir.mkdir()) throw IOException("ساخت پوشه ناموفق بود: $name")
        return wrap(dir)
    }

    override fun createFile(mimeType: String, name: String): Node {
        val created = File(file, name)
        if (!created.createNewFile()) throw IOException("فایل از قبل وجود دارد: $name")
        onChanged(created)
        return wrap(created)
    }

    override fun openInput(): InputStream = file.inputStream()

    override fun openOutput(): OutputStream {
        val stream = FileOutputStream(file)
        return object : OutputStream() {
            override fun write(b: Int) = stream.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = stream.write(b, off, len)
            override fun close() {
                // نوشتن کامل روی کارت قبل از هر حذفی
                stream.use { it.fd.sync() }
            }
        }
    }

    /** پوشه فقط وقتی خالی باشد حذف می‌شود. */
    override fun delete(): Boolean = file.delete().also { if (it) onChanged(file) }
}
