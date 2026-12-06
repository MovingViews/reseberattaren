package se.reseberattaren

import android.app.Application
import se.reseberattaren.service.Narrator

class ReseApp : Application() {
    lateinit var narrator: Narrator
        private set

    override fun onCreate() {
        super.onCreate()
        Settings.init(this)
        narrator = Narrator(this)
    }
}
