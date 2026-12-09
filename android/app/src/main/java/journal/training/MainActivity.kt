package journal.training

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color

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
            val colors = if (isSystemInDarkTheme()) {
                darkColorScheme(primary = Color(0xFF8DD6C3), background = Color(0xFF121C1A))
            } else {
                lightColorScheme(primary = Color(0xFF17685F), background = Color(0xFFF9FAF6))
            }
            MaterialTheme(colorScheme = colors) {
                TrainingJournal(dao)
            }
        }
    }
}
