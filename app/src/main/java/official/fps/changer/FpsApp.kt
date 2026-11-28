package official.fps.changer

import android.app.Application
import com.google.android.material.color.DynamicColors

class FpsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
    }
}
