package dev.openstudio

import android.app.Application
import dev.openstudio.flow.StudioRepository
import dev.openstudio.pbx.PbxBridge
import dev.openstudio.shizuku.ShizukuBridgeManager

class OpenStudioApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        StudioRepository.init(this)
        ShizukuBridgeManager.install(this)
        PbxBridge.start()
    }
}
