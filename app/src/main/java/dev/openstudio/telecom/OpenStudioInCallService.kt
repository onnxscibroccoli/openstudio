package dev.openstudio.telecom

import android.content.Intent
import android.telecom.Call
import android.telecom.InCallService

class OpenStudioInCallService : InCallService() {
    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            CallDirector.onStateChanged(call, state)
        }
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        call.registerCallback(callback)
        CallDirector.onCallAdded(this, call)
        startActivity(Intent(this, dev.openstudio.MainActivity::class.java).setAction("dev.openstudio.SHOW_CALL").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun onCallRemoved(call: Call) {
        call.unregisterCallback(callback)
        CallDirector.onCallRemoved(call)
        super.onCallRemoved(call)
    }
}
