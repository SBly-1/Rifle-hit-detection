package journal.training

import android.database.sqlite.SQLiteFullException
import android.system.ErrnoException
import android.system.OsConstants
import java.io.IOException

internal fun storageErrorMessage(failure: Throwable, fallback: Int): Int {
    for (cause in generateSequence(failure) { it.cause }) {
        if (cause is SQLiteFullException || cause is ErrnoException && cause.errno == OsConstants.ENOSPC) {
            return R.string.storage_full
        }
        // Some Android document providers return only a serialized IOException message.
        if (cause is IOException && (cause.message.orEmpty().contains("ENOSPC") ||
                cause.message.orEmpty().contains("No space left on device", ignoreCase = true))) {
            return R.string.storage_full
        }
    }
    return fallback
}
