package com.rafaelzen.explorer.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileOpsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var a: File
    private lateinit var b: File

    @Before
    fun setUp() {
        a = tmp.newFolder("a")
        b = tmp.newFolder("b")
    }

    private fun file(dir: File, name: String, text: String) =
        File(dir, name).apply { parentFile!!.mkdirs(); writeText(text) }

    private fun names(dir: File) = dir.list()!!.sorted()

    @Test
    fun copiesFileAndKeepsSource() {
        val src = file(a, "x.txt", "hello")
        src.setLastModified(1_000_000_000_000)
        val failed = FileOps.transfer(listOf(src), b, move = false, onConflict = ConflictChoice.SKIP)
        assertTrue(failed.isEmpty())
        assertEquals("hello", File(b, "x.txt").readText())
        assertEquals(1_000_000_000_000, File(b, "x.txt").lastModified())
        assertTrue(src.exists())
        assertEquals(listOf("x.txt"), names(b)) // nenhum temporário sobrando
    }

    @Test
    fun copiesFolderRecursivelyAndReportsProgress() {
        file(a, "dir/one.txt", "1")
        file(a, "dir/sub/two.txt", "22")
        var last = 0L to 0L
        FileOps.transfer(
            listOf(File(a, "dir")), b, move = false, onConflict = ConflictChoice.SKIP,
            onProgress = { done, total -> last = done to total },
        )
        assertEquals("22", File(b, "dir/sub/two.txt").readText())
        assertEquals(3L to 3L, last)
    }

    @Test
    fun skipLeavesExistingTargetUntouched() {
        val src = file(a, "x.txt", "new")
        file(b, "x.txt", "old")
        val failed = FileOps.transfer(listOf(src), b, move = true, onConflict = ConflictChoice.SKIP)
        assertTrue(failed.isEmpty())
        assertEquals("old", File(b, "x.txt").readText())
        assertTrue(src.exists())
    }

    @Test
    fun keepBothCreatesNumberedCopy() {
        val src = file(a, "x.tar.gz", "new")
        file(b, "x.tar.gz", "old")
        file(b, "x.tar (1).gz", "taken")
        FileOps.transfer(listOf(src), b, move = false, onConflict = ConflictChoice.KEEP_BOTH)
        assertEquals("old", File(b, "x.tar.gz").readText())
        assertEquals("new", File(b, "x.tar (2).gz").readText())
    }

    @Test
    fun replaceOverwritesFile() {
        val src = file(a, "x.txt", "new")
        file(b, "x.txt", "old")
        FileOps.transfer(listOf(src), b, move = false, onConflict = ConflictChoice.REPLACE)
        assertEquals("new", File(b, "x.txt").readText())
        assertEquals(listOf("x.txt"), names(b))
    }

    @Test
    fun replaceMergesFolders() {
        file(a, "dir/same.txt", "new")
        file(a, "dir/added.txt", "added")
        file(b, "dir/same.txt", "old")
        file(b, "dir/kept.txt", "kept")
        val failed = FileOps.transfer(listOf(File(a, "dir")), b, move = true, onConflict = ConflictChoice.REPLACE)
        assertTrue(failed.isEmpty())
        assertEquals(listOf("added.txt", "kept.txt", "same.txt"), names(File(b, "dir")))
        assertEquals("new", File(b, "dir/same.txt").readText())
        assertFalse(File(a, "dir").exists())
    }

    @Test
    fun replaceNeverSwapsFileForFolder() {
        val src = file(a, "thing", "file")
        file(b, "thing/inside.txt", "precious")
        FileOps.transfer(listOf(src), b, move = false, onConflict = ConflictChoice.REPLACE)
        assertEquals("precious", File(b, "thing/inside.txt").readText())
        assertEquals("file", File(b, "thing (1)").readText())
    }

    @Test
    fun moveRemovesSource() {
        file(a, "dir/one.txt", "1")
        val failed = FileOps.transfer(listOf(File(a, "dir")), b, move = true, onConflict = ConflictChoice.SKIP)
        assertTrue(failed.isEmpty())
        assertFalse(File(a, "dir").exists())
        assertEquals("1", File(b, "dir/one.txt").readText())
    }

    @Test
    fun copyIntoSameFolderDuplicates() {
        val src = file(a, "x.txt", "hello")
        FileOps.transfer(listOf(src), a, move = false, onConflict = ConflictChoice.SKIP)
        assertEquals(listOf("x (1).txt", "x.txt"), names(a))
    }

    @Test
    fun moveIntoSameFolderIsNoOp() {
        val src = file(a, "x.txt", "hello")
        val failed = FileOps.transfer(listOf(src), a, move = true, onConflict = ConflictChoice.REPLACE)
        assertTrue(failed.isEmpty())
        assertEquals(listOf("x.txt"), names(a))
        assertEquals("hello", src.readText())
    }

    @Test
    fun refusesToCopyFolderIntoItself() {
        file(a, "dir/one.txt", "1")
        val dir = File(a, "dir")
        val inner = File(dir, "inner").apply { mkdirs() }
        assertEquals(listOf(dir), FileOps.transfer(listOf(dir), inner, move = false, onConflict = ConflictChoice.SKIP))
        assertEquals(listOf(dir), FileOps.transfer(listOf(dir), dir, move = true, onConflict = ConflictChoice.SKIP))
        assertTrue(inner.list()!!.isEmpty())
    }

    @Test
    fun cancelledReplaceKeepsOldTarget() {
        val src = file(a, "big.bin", "n".repeat(1024 * 1024))
        file(b, "big.bin", "old")
        var calls = 0
        var cancelled = false
        try {
            FileOps.transfer(
                listOf(src), b, move = false, onConflict = ConflictChoice.REPLACE,
                checkCancelled = { if (++calls > 4) throw InterruptedException() },
            )
        } catch (e: InterruptedException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertEquals("old", File(b, "big.bin").readText())
        assertEquals(listOf("big.bin"), names(b))
    }

    @Test
    fun countsConflictsOnlyFromOtherFolders() {
        val x = file(a, "x.txt", "1")
        val y = file(a, "y.txt", "2")
        file(b, "x.txt", "old")
        assertEquals(1, FileOps.countConflicts(listOf(x, y), b))
        assertEquals(0, FileOps.countConflicts(listOf(x, y), a))
    }

    @Test
    fun deleteRemovesFoldersRecursively() {
        file(a, "dir/sub/one.txt", "1")
        assertTrue(FileOps.delete(listOf(File(a, "dir"))).isEmpty())
        assertFalse(File(a, "dir").exists())
    }

    @Test
    fun isInsideDoesNotMatchSiblingPrefix() {
        assertTrue(FileOps.isInside(File(a, "x/y"), a))
        assertTrue(FileOps.isInside(a, a))
        assertFalse(FileOps.isInside(File(tmp.root, "ab"), a))
    }
}
