package dev.openstudio

import android.app.Application
import dev.openstudio.flow.StudioRepository
import dev.openstudio.pbx.PbxBridge
import dev.openstudio.shizuku.ShizukuBridgeManager

class OpenStudioApp : Application() {
    override fun onCreate() {
        super.onCreate()
        StudioRepository.init(this)
        ShizukuBridgeManager.install(this)
        val port = PbxBridge.start(5060)
        if (port > 0) {
            val extension = StudioRepository.rules().handsetExtension.ifBlank { "1000" }
            PbxBridge.nativeUpsertExtension(extension, extension, "Handset")
        }
    }
}
