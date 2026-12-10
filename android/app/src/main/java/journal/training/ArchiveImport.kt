package journal.training

import android.content.Context
import android.content.SharedPreferences
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.security.MessageDigest
import java.io.IOException

internal enum class ConflictPolicy { Skip, Replace }
internal data class ImportResult(val added: Int, val replaced: Int, val skipped: Int)

private fun String.owner() = substringAfter('/').substringBefore('/')
private fun Context.editingPrefs() = getSharedPreferences("journal-editing", Context.MODE_PRIVATE)

internal object ImportRecovery {
    val refresh = MutableStateFlow(0)
    val needsRecovery = MutableStateFlow(0)
    private val mutex = Mutex()

    suspend fun apply(dao: JournalDao, prefs: SharedPreferences) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val pending = dao.importedDrafts() ?: return@withLock
            val patch = JSONObject(pending.patch)
            val editor = prefs.edit()
            for (key in patch.keys()) {
                when (val value = patch.get(key)) {
                    JSONObject.NULL -> editor.remove(key)
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    else -> error("Unknown draft type")
                }
            }
            // Replaying the same patch after process death is idempotent.
            check(editor.commit())
            dao.finishImportedDrafts()
        }
    }

    suspend fun apply(dao: JournalDao, context: Context) = apply(dao, context.editingPrefs())
}

internal class ArchiveImporter(
    context: Context, private val db: JournalDatabase,
    private val prefs: SharedPreferences = context.editingPrefs(),
    private val photos: SeriesPhotos = SeriesPhotos(context.filesDir),
) {
    private val dao = db.journalDao()

    suspend fun conflicts(archive: VerifiedArchive): Set<String> = withContext(Dispatchers.IO) {
        photos.withPhotoFiles {
            ImportRecovery.apply(dao, prefs)
            compare(archive, dao.readBackupSnapshot { prefs.all }).conflicts
        }
    }

    private data class Comparison(val conflicts: Set<String>, val identical: Set<String>)
    private data class Draft(val key: String, val value: Any?)

    // Equality is independent of database ordering and the private filename chosen on this device.
    private fun contents(s: BackupSnapshot): Map<String, Set<Any>> {
        val owners = s.series.associate { it.id to it.trainingId }
        val groups = mutableMapOf<String, MutableSet<Any>>()
        fun add(owner: String, row: Any) { groups.getOrPut(owner) { mutableSetOf() }.add(row) }
        s.trainings.forEach { add(it.id, it) }
        s.series.forEach { add(it.trainingId, it) }
        s.results.forEach { add(owners.getValue(it.seriesId), it) }
        s.marks.forEach { add(owners.getValue(it.seriesId), it) }
        s.scoreUndo.forEach { add(owners.getValue(it.seriesId), it) }
        s.markUndo.forEach { add(owners.getValue(it.seriesId), it) }
        s.attachments.forEach { add(owners.getValue(it.seriesId), it.copy(fileRef = "")) }
        s.drafts.forEach { (key, value) -> add(key.owner(), Draft(key, value)) }
        return groups
    }

    private fun compare(archive: VerifiedArchive, existing: BackupSnapshot): Comparison {
        val data = archive.data
        val source = contents(BackupSnapshot(data.trainings, data.series, data.results, data.photos,
            data.marks, data.scoresUndo, data.marksUndo, data.drafts))
        val local = contents(existing)
        val overlaps = source.keys.intersect(local.keys)
        val conflicts = overlaps.filterTo(mutableSetOf()) { source[it] != local[it] }
        for (row in existing.attachments) {
            val owner = data.owners[row.seriesId] ?: continue
            if (owner !in overlaps || owner in conflicts) continue
            val digest = MessageDigest.getInstance("SHA-256")
            val digestHex = try {
                photos.file(row).inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                }
                BackupFormat.digestHex(digest.digest())
            } catch (_: IOException) { null }
            if (digestHex != archive.photoDigests.getValue(row.id)) conflicts.add(owner)
        }
        return Comparison(conflicts, overlaps - conflicts)
    }

    private fun checkOwnership(data: ArchiveData, existing: BackupSnapshot, included: Set<String>) {
        val owners = existing.series.associate { it.id to it.trainingId }
        fun checkRows(previous: Map<String, String?>, incoming: List<Pair<String, String>>) {
            for ((id, owner) in incoming) require(owner !in included || id !in previous || previous[id] == owner) {
                "A child ID belongs to another training"
            }
        }
        checkRows(owners, data.series.map { it.id to it.trainingId })
        checkRows(existing.attachments.associate { it.id to owners[it.seriesId] }, data.photos.map { it.id to data.owners.getValue(it.seriesId) })
        val storedResults = existing.results.associate { it.id to owners[it.seriesId] } + existing.scoreUndo.filter { it.change == ScoreChange.Delete }.associate { it.resultId!! to owners[it.seriesId] }
        val storedMarks = existing.marks.associate { it.id to owners[it.seriesId] } + existing.markUndo.filter { it.change == MarkChange.Delete }.associate { it.markId to owners[it.seriesId] }
        checkRows(storedResults, data.results.map { it.id to data.owners.getValue(it.seriesId) } + data.scoresUndo.filter { it.change == ScoreChange.Delete }.map { it.resultId!! to data.owners.getValue(it.seriesId) })
        checkRows(storedMarks, data.marks.map { it.id to data.owners.getValue(it.seriesId) } + data.marksUndo.filter { it.change == MarkChange.Delete }.map { it.markId to data.owners.getValue(it.seriesId) })
    }

    suspend fun restore(archive: VerifiedArchive, policy: ConflictPolicy, confirmed: Set<String>): ImportResult = withContext(Dispatchers.IO) {
        val data = archive.data
        photos.withPhotoFiles {
            // Import, prune, attachment replacement and export all take the same file lock first.
            ImportRecovery.apply(dao, prefs)
            val createdFiles = mutableListOf<File>()
            var committed = false
            try {
                withContext(NonCancellable) {
                    val result = db.withTransaction {
                        val existing = dao.readBackupSnapshot { prefs.all }
                        val (conflicts, identical) = compare(archive, existing)
                        if (policy == ConflictPolicy.Replace) require(confirmed.containsAll(conflicts))
                        val included = data.trainingIds - identical - if (policy == ConflictPolicy.Skip) conflicts else emptySet()
                        checkOwnership(data, existing, included)
                        fun include(seriesId: String) = data.owners.getValue(seriesId) in included
                        val newPhotos = data.photos.filter { include(it.seriesId) }.map { row ->
                            val new = row.copy(fileRef = "${UUID.randomUUID()}.photo")
                            val file = photos.file(new)
                            val parent = requireNotNull(file.parentFile)
                            check(parent.isDirectory || parent.mkdirs())
                            check(file.createNewFile()); createdFiles.add(file)
                            archive.photos.getValue(row.id).inputStream().use { source ->
                                file.outputStream().use { dest -> source.copyTo(dest); dest.fd.sync() }
                            }
                            new
                        }
                        val replacements = included.intersect(conflicts)
                        for (id in replacements) dao.deleteTraining(id)
                        dao.restoreTrainings(data.trainings.filter { it.id in included })
                        dao.restoreSeries(data.series.filter { it.trainingId in included })
                        dao.restoreResults(data.results.filter { include(it.seriesId) })
                        dao.restoreAttachments(newPhotos)
                        dao.restoreMarks(data.marks.filter { include(it.seriesId) })
                        dao.restoreScoreUndo(data.scoresUndo.filter { include(it.seriesId) })
                        dao.restoreMarkUndo(data.marksUndo.filter { include(it.seriesId) })
                        val patch = JSONObject()
                        for (key in existing.drafts.keys) if (key.owner() in included && key !in data.drafts) patch.put(key, JSONObject.NULL)
                        for ((key, value) in data.drafts) if (key.owner() in included && existing.drafts[key] != value) patch.put(key, value)
                        if (patch.length() != 0) dao.enqueueImportedDrafts(ImportDraftBatch(patch = patch.toString()))
                        ImportResult(included.size - replacements.size, replacements.size, data.trainingIds.size - included.size)
                    }
                    committed = true
                    try {
                        ImportRecovery.apply(dao, prefs)
                    } catch (failure: Exception) {
                        ImportRecovery.needsRecovery.value++
                        throw failure
                    }
                    ImportRecovery.refresh.value++
                    result
                }
            } finally {
                if (!committed) createdFiles.forEach { it.delete() }
            }
        }
    }
}
