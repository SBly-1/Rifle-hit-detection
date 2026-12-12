package journal.training

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.toArgb

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        val mode = JournalAppearance.read(newBase).nightMode
        val locale = JournalLanguage.read(newBase).locale
        applyOverrideConfiguration(Configuration().apply {
            if (mode != null) uiMode = mode
            setLocale(locale)
        })
    }

    override fun onStart() {
        super.onStart()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            splashScreen.setSplashScreenTheme(JournalThemeColor.read(this).launchStyle(JournalAppearance.read(this)))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.JournalTheme)
        super.onCreate(savedInstanceState)
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        window.setBackgroundDrawable(ColorDrawable(JournalThemeColor.read(this).scheme(dark).background.toArgb()))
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
