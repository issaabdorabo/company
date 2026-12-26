package com.example.util

import com.example.InventoryApp
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class InventoryFirebaseMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        (application as? InventoryApp)?.registerPushTokenAsync(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val title = message.notification?.title
            ?: message.data["title"]
            ?: "تنبيه من مخزني الذكي"
        val body = message.notification?.body
            ?: message.data["body"]
            ?: return
        AppNotificationManager(this).notifyOperation(title, body)
    }
}
