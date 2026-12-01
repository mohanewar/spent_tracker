package com.cardtrack.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.cardtrack.CardTrackApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Receives every incoming SMS; only card alerts are kept (see [SmsParser]). */
class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (messages.isEmpty()) return

        // Long SMS arrive in several parts: join them per sender.
        val bySender = messages.groupBy { it.originatingAddress.orEmpty() }
            .mapValues { (_, parts) -> parts.joinToString("") { it.messageBody.orEmpty() } }

        val repo = (context.applicationContext as CardTrackApp).container.repository
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val now = System.currentTimeMillis()
                bySender.forEach { (sender, body) ->
                    try {
                        repo.ingestSms(sender, body, now, live = true)
                    } catch (e: Exception) {
                        repo.recordError("reading a new SMS", e, body, sender)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
