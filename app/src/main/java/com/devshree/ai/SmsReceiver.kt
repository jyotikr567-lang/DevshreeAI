package com.devshree.ai

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action == Telephony.Sms.Intents.SMS_RECEIVED_ACTION) {
            // नया SMS Inbox में सेव होने पर DevshreeService अपने आप readLastSms() से पढ़ लेगी
        }
    }
}
