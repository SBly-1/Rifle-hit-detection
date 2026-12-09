package journal.training

import android.content.Context
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class ArchiveImportTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = TrainingRow("train-a", "2026-10-12", "A")
    private val section = SeriesRow("series-a", root.id, 0)
    private val result = ResultRow("result/0", section.id, 0, "9.2")
    private val attachment = AttachmentRow("img", section.id, "ignored-local-name")
    private val mark = MarkRow("mark", section.id, 0, 0.1, 0.4, resultId = result.id)
    private val draftText = JSONObject().put("title", "draft only").put("date", root.date).toString()
    private val snapshot = BackupSnapshot(listOf(root), listOf(section), listOf(result), listOf(attachment),
        listOf(mark), emptyList(), emptyList(), mapOf("card/only" to draftText))
    private val photo get() = ByteArrayOutputStream().use { output ->
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).also {
            it.compress(Bitmap.CompressFormat.PNG, 100, output); it.recycle()
        }; output.toByteArray()
    }

    private class Fixture(context: Context) : AutoCloseable {
        val id = UUID.randomUUID().toString()
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        val dao = db.journalDao()
        val prefs = context.getSharedPreferences(id, Context.MODE_PRIVATE)
        val dir = File(context.cacheDir, id).also { check(it.mkdir()) }
        val photos = SeriesPhotos(dir)
        val importer = ArchiveImporter(context, db, prefs, photos)
        private val app = context
        override fun close() { db.close(); app.deleteSharedPreferences(id); dir.deleteRecursively() }
    }

    private fun zip(data: JSONObject = snapshot.dataJson(), bytes: ByteArray = photo,
        photoPath: String = "photos/img.bin", changeManifest: (JSONObject) -> Unit = {}): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            val items = JSONArray()
            for ((path, content) in mapOf("data.json" to data.toString().toByteArray(), photoPath to bytes)) {
                zip.putNextEntry(ZipEntry(path)); zip.write(content); zip.closeEntry()
                items.put(JSONObject().put("path", path).put("size", content.size).put("sha256",
                    BackupFormat.digestHex(MessageDigest.getInstance("SHA-256").digest(content))))
            }
            val manifest = JSONObject().put("version", 1).put("files", items).also(changeManifest)
            zip.putNextEntry(ZipEntry("manifest.json")); zip.write(manifest.toString().toByteArray()); zip.closeEntry()
        }
        return output.toByteArray()
    }

    @Test fun cleanInstallRepeatSkipReplaceAndRecoverDrafts() = runBlocking {
        Fixture(context).use { f ->
            val pixels = photo
            verifyArchive(f.dir, zip(bytes = pixels).inputStream()).use { archive ->
                assertEquals(emptySet<String>(), f.importer.conflicts(archive))
                assertEquals(ImportResult(2, 0, 0), f.importer.restore(archive, ConflictPolicy.Skip, emptySet()))
                val retained = f.dao.attachment(section.id)!!
                assertArrayEquals(pixels, f.photos.file(retained).readBytes())
                assertEquals(draftText, f.prefs.getString("card/only", null))
                assertEquals(listOf(mark), f.dao.marks(section.id))
                assertEquals(listOf(result), f.dao.results(section.id))
                assertTrue(f.importer.conflicts(archive).isEmpty())
                assertEquals(ImportResult(0, 0, 2), f.importer.restore(archive, ConflictPolicy.Replace, emptySet()))
                assertEquals(retained, f.dao.attachment(section.id))
                f.photos.file(retained).appendBytes(byteArrayOf(42))
                assertEquals(setOf(root.id), f.importer.conflicts(archive))
                f.photos.file(retained).writeBytes(pixels)
                val other = root.copy(id = "other", title = "Separate")
                f.dao.insertTraining(other); f.dao.updateTraining(root.copy(title = "Modified"))
                f.prefs.edit().putString("card/only", "local").putString("card/other", "keep").commit()
                val conflicts = f.importer.conflicts(archive)
                assertEquals(setOf(root.id, "only"), conflicts)
                assertEquals(ImportResult(0, 0, 2), f.importer.restore(archive, ConflictPolicy.Skip, conflicts))
                assertEquals(retained, f.dao.attachment(section.id)); assertEquals("local", f.prefs.getString("card/only", null))
                assertTrue(runCatching { f.importer.restore(archive, ConflictPolicy.Replace, emptySet()) }.isFailure)
                assertEquals(ImportResult(0, 2, 0), f.importer.restore(archive, ConflictPolicy.Replace, conflicts))
                val restored = f.dao.readBackupSnapshot { f.prefs.all }
                assertEquals(setOf(root, other), restored.trainings.toSet()); assertEquals(listOf(section), restored.series)
                assertEquals(draftText, restored.drafts["card/only"]); assertEquals("keep", restored.drafts["card/other"])
                assertEquals(listOf(mark), restored.marks); assertEquals(listOf(result), restored.results)
                f.photos.prune(f.dao)
                assertFalse(f.photos.file(retained).exists())
                assertArrayEquals(pixels, f.photos.file(restored.attachments.single()).readBytes())
            }
            val pending = ImportDraftBatch(patch = JSONObject().put("card/after-crash", draftText).toString())
            f.dao.enqueueImportedDrafts(pending)
            ImportRecovery.apply(f.dao, f.prefs); ImportRecovery.apply(f.dao, f.prefs)
            assertEquals(draftText, f.prefs.getString("card/after-crash", null)); assertNull(f.dao.importedDrafts())
        }
    }

    @Test fun importedScoresHaveRoomDecimalRepresentation() = runBlocking {
        Fixture(context).use { f ->
            val source = snapshot.copy(results = listOf(result.copy(value = "9,50")))
            verifyArchive(f.dir, zip(data = source.dataJson()).inputStream()).use { archive ->
                f.importer.restore(archive, ConflictPolicy.Skip, emptySet())
            }
            val stored = f.dao.results(section.id).single().value
            assertEquals("9.50", stored)
            assertEquals("9.50".toBigDecimal(), stored.toBigDecimal())
        }
    }

    @Test fun malformedArchivesLeaveEverythingUntouched() = runBlocking {
        Fixture(context).use { f ->
            f.dao.insertTraining(root); f.prefs.edit().putString("card/only", draftText).commit()
            val before = f.dao.readBackupSnapshot { f.prefs.all }
            val invalidReference = snapshot.copy(marks = listOf(mark.copy(resultId = "missing"))).dataJson()
            for (bad in listOf(zip(data = invalidReference), zip(photoPath = "../escape"), zip(bytes = byteArrayOf(1,2,3)),
                zip { it.put("version", 900) }, zip { it.getJSONArray("files").getJSONObject(0).put("sha256", "0".repeat(64)) }, zip().copyOf(31))) {
                assertTrue(runCatching { verifyArchive(f.dir, bad.inputStream()).close() }.isFailure)
                assertEquals(before, f.dao.readBackupSnapshot { f.prefs.all })
                assertTrue(f.dir.listFiles()!!.isEmpty())
            }
            // A valid source with a child ID already owned by a different card cannot replace it.
            val other = root.copy(id = "other"); f.dao.insertTraining(other); f.dao.restoreSeries(listOf(section.copy(trainingId = other.id)))
            val intact = f.dao.readBackupSnapshot { f.prefs.all }
            verifyArchive(f.dir, zip().inputStream()).use { archive ->
                assertTrue(runCatching { f.importer.restore(archive, ConflictPolicy.Replace, setOf(root.id, "only")) }.isFailure)
            }
            assertEquals(intact, f.dao.readBackupSnapshot { f.prefs.all })
        }
    }
}
