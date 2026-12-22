package com.example.sdcardmanager

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.OutputStream

class CopyEngineTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeNode(
        val file: File,
        val corrupt: Boolean = false,
        val failList: Boolean = false
    ) : Node {
        override val name: String get() = file.name
        override val isDirectory get() = file.isDirectory
        override val mimeType = "application/octet-stream"
        private fun wrap(f: File) = FakeNode(f, corrupt, failList)
        override fun children(): List<Node> {
            if (failList && name == "locked") throw IOException("no access")
            return file.listFiles()!!.sorted().map(::wrap)
        }
        override fun stat() = Stat(file.length(), file.lastModified())
        override fun createDirectory(name: String) = wrap(File(file, name).apply { check(mkdir()) })
        override fun createFile(mimeType: String, name: String) =
            wrap(File(file, name).apply { check(createNewFile()) })
        override fun openInput() = file.inputStream()
        override fun openOutput(): OutputStream {
            val real = file.outputStream()
            if (!corrupt) return real
            return object : OutputStream() {
                override fun write(b: Int) = real.write(b xor 1)
                override fun close() = real.close()
            }
        }
        override fun delete() = file.delete()
    }

    private fun dirs(): Pair<File, File> {
        val src = tmp.newFolder("src")
        File(src, "a.txt").writeText("hello")
        File(src, "sub/deep").mkdirs()
        File(src, "sub/deep/b.txt").writeText("world")
        return src to tmp.newFolder("dst")
    }

    private fun run(
        src: File, dst: File, move: Boolean = false, reuse: Boolean = true,
        corrupt: Boolean = false, failList: Boolean = false, engine: CopyEngine = CopyEngine()
    ) = engine.run(FakeNode(src, failList = failList), FakeNode(dst, corrupt), move, reuse)

    @Test fun copyKeepsSource() {
        val (src, dst) = dirs()
        assertEquals(Result(2, 0, 0), run(src, dst))
        assertEquals("world", File(dst, "sub/deep/b.txt").readText())
        assertTrue(File(src, "a.txt").exists())
    }

    @Test fun moveEmptiesSourceButKeepsRoot() {
        val (src, dst) = dirs()
        run(src, dst, move = true)
        assertTrue(src.exists())
        assertEquals(0, src.list()!!.size)
        assertEquals("hello", File(dst, "a.txt").readText())
    }

    @Test fun neverOverwritesAndSkipsIdentical() {
        val (src, dst) = dirs()
        File(dst, "A.TXT").writeText("other")
        run(src, dst)
        assertEquals("other", File(dst, "A.TXT").readText())
        assertEquals("hello", File(dst, "a (1).txt").readText())
        File(dst, "A.TXT").delete()
        File(dst, "a (1).txt").renameTo(File(dst, "a.txt"))
        assertEquals(Result(0, 2, 0), run(src, dst))
    }

    @Test fun corruptCopyIsRemovedAndSourceKept() {
        val (src, dst) = dirs()
        assertThrows(IOException::class.java) { run(src, dst, move = true, corrupt = true) }
        assertTrue(File(src, "a.txt").exists())
        assertFalse(File(dst, "a.txt").exists())
    }

    @Test fun unreadableFolderAbortsBeforeDeleting() {
        val (src, dst) = dirs()
        File(src, "locked").mkdir()
        assertThrows(IOException::class.java) { run(src, dst, move = true, failList = true) }
        assertTrue(File(src, "a.txt").exists())
    }

    @Test fun filesAddedDuringMoveSurvive() {
        val (src, dst) = dirs()
        val engine = CopyEngine(onProgress = { _, _ -> File(src, "sub/new.jpg").writeText("new") })
        run(src, dst, move = true, engine = engine)
        assertEquals("new", File(src, "sub/new.jpg").readText())
    }

    @Test fun destinationInsideSourceTerminates() {
        val (src, _) = dirs()
        val inner = File(src, "backup").apply { mkdir() }
        assertEquals(2, run(src, inner).copied)
    }

    @Test fun realFileNodeMoves() {
        val (src, dst) = dirs()
        assertEquals(Result(2, 0, 0), CopyEngine().run(FileNode(src), FileNode(dst), true, true))
        assertEquals("world", File(dst, "sub/deep/b.txt").readText())
        assertEquals(0, src.list()!!.size)
    }

    @Test fun nestedFoldersAreRejected() {
        val (src, dst) = dirs()
        val inner = File(src, "sub")
        assertNotNull(Locations.problem(src, inner, false))
        assertNotNull(Locations.problem(inner, src, true))
        assertNull(Locations.problem(inner, src, false))
        assertNull(Locations.problem(src, dst, true))
    }
}
