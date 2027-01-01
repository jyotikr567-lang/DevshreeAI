package com.devshree.ai

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Telephony.Sms.Intents.SMS_RECEIVED_ACTION) {
            val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
            if (messages.isNullOrEmpty()) return

            val sender = messages[0].displayOriginatingAddress ?: "Unknown"
            val fullBody = StringBuilder()
            for (msg in messages) {
                fullBody.append(msg.messageBody ?: "")
            }

            val serviceIntent = Intent(context, DevshreeService::class.java).apply {
                action = DevshreeService.ACTION_READ_SMS
                putExtra("sms_sender", sender)
                putExtra("sms_body", fullBody.toString())
            }
            context.startForegroundService(serviceIntent)
        }
    }
}
