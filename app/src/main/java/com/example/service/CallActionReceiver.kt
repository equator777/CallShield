package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        when (intent?.action) {
            ACTION_ANSWER_CALL -> CallManager.answer()
            ACTION_DECLINE_CALL -> CallManager.reject()
            ACTION_HANGUP_CALL -> CallManager.disconnect()
        }
    }

    companion object {
        const val ACTION_ANSWER_CALL = "com.example.callshield.ACTION_ANSWER_CALL"
        const val ACTION_DECLINE_CALL = "com.example.callshield.ACTION_DECLINE_CALL"
        const val ACTION_HANGUP_CALL = "com.example.callshield.ACTION_HANGUP_CALL"
    }
}
