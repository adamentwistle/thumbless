package dev.agentphone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon

/** Puts the question on screen into a notification as well, so it can be answered from a watch. */
class Questions : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        PhoneService.instance?.overlay?.answer(intent.getIntExtra(ID, 0), intent.getBooleanExtra(YES, false))
    }

    companion object {
        private const val CHANNEL = "questions"
        private const val ID = "id"
        private const val YES = "yes"

        fun show(context: Context, id: Int, title: String, detail: String, yes: String) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (!manager.areNotificationsEnabled()) return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Questions", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Asks before it sends, pays or deletes"
                    setSound(null, null) // The card on the screen is already asking.
                },
            )
            fun action(label: String, answer: Boolean) = Notification.Action.Builder(
                null as Icon?, label,
                PendingIntent.getBroadcast(
                    context, id * 2 + if (answer) 1 else 0, Intent(context, Questions::class.java).putExtra(ID, id).putExtra(YES, answer),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
                ),
            ).setAuthenticationRequired(answer).build() // Anyone may say no; only the owner may say yes.
            manager.notify(
                1,
                Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_hand_small).setContentTitle(title).setContentText(detail)
                    .setStyle(Notification.BigTextStyle().bigText(detail)).setCategory(Notification.CATEGORY_REMINDER)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setPublicVersion(Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_hand_small).setContentTitle("Thumbless has a question").build())
                    .addAction(action("Don't", false)).addAction(action(yes, true)).setOnlyAlertOnce(true).build(),
            )
        }

        fun clear(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(1)
    }
}
