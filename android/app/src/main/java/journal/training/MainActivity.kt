package journal.training

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        val mode = JournalAppearance.read(newBase).nightMode
        val locale = JournalLanguage.read(newBase).overrideLocale(newBase.resources.configuration.locales[0])
        if (mode == null && locale == null) return
        applyOverrideConfiguration(Configuration().apply {
            if (mode != null) uiMode = mode
            if (locale != null) setLocales(LocaleList(locale))
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        JournalAppearance.read(this).syncLauncherIcon(this)
        enableEdgeToEdge(navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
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
