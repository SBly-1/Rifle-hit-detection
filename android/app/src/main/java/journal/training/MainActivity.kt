package journal.training

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val dao = JournalDatabase.get(this).journalDao()
        setContent {
            LaunchedEffect(dao) {
                val photos = SeriesPhotos(filesDir)
                dao.observePhotoRefs().collect { photos.prune(dao) }
            }
            JournalTheme {
                TrainingJournal(dao)
            }
        }
    }
}
