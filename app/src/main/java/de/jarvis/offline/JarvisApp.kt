package de.jarvis.offline
import android.app.Application
import de.jarvis.offline.data.Repository
import de.jarvis.offline.reminders.Reminders
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
class JarvisApp : Application() {
    val repository by lazy { Repository(this) }
    override fun onCreate() {
        super.onCreate()
        if (Application.getProcessName()!=packageName) return
        PDFBoxResourceLoader.init(this)
        Reminders.channel(this)
    }
}
