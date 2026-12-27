package dev.agentphone

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.provider.AlarmClock
import android.provider.Settings
import android.view.KeyEvent

/** Things Android does when asked, with no screens to find a way through. */
object Direct {
    val KINDS = listOf("timer", "alarm", "torch", "volume", "media")

    /** Pages of the phone's settings that can be opened by name. */
    val PAGES = linkedMapOf(
        "wifi" to Settings.ACTION_WIFI_SETTINGS,
        "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
        "airplane_mode" to Settings.ACTION_AIRPLANE_MODE_SETTINGS,
        "network" to Settings.ACTION_WIRELESS_SETTINGS,
        "hotspot" to "android.settings.TETHER_SETTINGS",
        "data_usage" to Settings.ACTION_DATA_USAGE_SETTINGS,
        "display" to Settings.ACTION_DISPLAY_SETTINGS,
        "dark_theme" to "android.settings.DARK_THEME_SETTINGS",
        "night_light" to Settings.ACTION_NIGHT_DISPLAY_SETTINGS,
        "sound" to Settings.ACTION_SOUND_SETTINGS,
        "do_not_disturb" to Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS,
        "notifications" to "android.settings.NOTIFICATION_SETTINGS",
        "battery_saver" to Settings.ACTION_BATTERY_SAVER_SETTINGS,
        "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
        "apps" to Settings.ACTION_APPLICATION_SETTINGS,
        "storage" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
        "language" to Settings.ACTION_LOCALE_SETTINGS,
        "keyboard" to Settings.ACTION_INPUT_METHOD_SETTINGS,
        "date_and_time" to Settings.ACTION_DATE_SETTINGS,
        "accessibility" to Settings.ACTION_ACCESSIBILITY_SETTINGS,
        "security" to Settings.ACTION_SECURITY_SETTINGS,
        "about_phone" to Settings.ACTION_DEVICE_INFO_SETTINGS,
        "all" to Settings.ACTION_SETTINGS,
    )

    /** False if this phone doesn't have that page by itself, and the front page of Settings was opened instead. */
    fun openSettings(context: Context, page: String): Boolean {
        val action = PAGES[page] ?: throw ToolError("Unknown page \"$page\". Use one of: ${PAGES.keys.joinToString()}")
        for (wanted in listOf(action, Settings.ACTION_SETTINGS).distinct()) {
            try {
                context.startActivity(Intent(wanted).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                return wanted == action
            } catch (e: ActivityNotFoundException) {
                continue
            } catch (e: SecurityException) { // Some phones keep a page to themselves.
                continue
            }
        }
        throw ToolError("Settings couldn't be opened.")
    }

    /** Does it, and says what is known about how it went. */
    fun control(context: Context, what: String, value: String, label: String): String = when (what) {
        "timer" -> {
            val seconds = value.trim().toIntOrNull()?.takeIf { it in 1..86_400 } ?: throw ToolError("For a timer, value is the number of seconds, from 1 to 86400.")
            clock(context, Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds), label)
        }
        "alarm" -> {
            val at = Routine.minutes(value.trim()) ?: throw ToolError("For an alarm, value is a 24-hour time such as 07:30.")
            clock(context, Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, at / 60).putExtra(AlarmClock.EXTRA_MINUTES, at % 60), label)
        }
        "torch" -> torch(context, onOff(value))
        "volume" -> volume(context, value)
        "media" -> media(context, value)
        else -> throw ToolError("Unknown control \"$what\". Use one of: ${KINDS.joinToString()}")
    }

    private fun clock(context: Context, intent: Intent, label: String): String {
        if (label.isNotBlank()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label.take(80))
        try {
            context.startActivity(intent.putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            throw ToolError("The clock app here can't be asked directly. Open it instead.")
        } catch (e: SecurityException) {
            throw ToolError("The clock app here can't be asked directly. Open it instead.")
        }
        return "The clock app took it. If its screen is open and shows something to confirm, do that; otherwise it is set."
    }

    fun onOff(value: String) = when (value.trim().lowercase()) {
        "on" -> true
        "off" -> false
        else -> throw ToolError("value must be on or off.")
    }

    private fun torch(context: Context, on: Boolean): String {
        val cameras = context.getSystemService(CameraManager::class.java)
        try {
            val light = cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it)[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true }
                ?: throw ToolError("This phone has no torch.")
            cameras.setTorchMode(light, on)
        } catch (e: CameraAccessException) {
            throw ToolError("The torch can't be used right now, perhaps because the camera is open.")
        }
        return "The torch is ${if (on) "on" else "off"}."
    }

    /** What [value] asks for as a step on a scale up to [most]: a percentage, or a bit up or down from [now]. */
    fun level(value: String, now: Int, most: Int): Int {
        val bit = maxOf(1, most / 7)
        return when (val asked = value.trim().lowercase().removeSuffix("%").trim()) {
            "up" -> minOf(most, now + bit)
            "down" -> maxOf(0, now - bit)
            "mute" -> 0
            else -> {
                val percent = asked.toIntOrNull()?.takeIf { it in 0..100 } ?: throw ToolError("For volume, value is 0 to 100, up, down or mute.")
                // Asking for a little should never come out as silence.
                Math.round(percent * most / 100f).coerceAtLeast(if (percent > 0) 1 else 0)
            }
        }
    }

    private fun volume(context: Context, value: String): String {
        val audio = context.getSystemService(AudioManager::class.java)
        val most = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, level(value, audio.getStreamVolume(AudioManager.STREAM_MUSIC), most), AudioManager.FLAG_SHOW_UI)
        return "The media volume is now ${audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / most}%. The ringer and alarms have their own, under open_settings sound."
    }

    private fun media(context: Context, value: String): String {
        val key = when (value.trim().lowercase()) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> throw ToolError("For media, value is play, pause, next or previous.")
        }
        val audio = context.getSystemService(AudioManager::class.java)
        val before = audio.isMusicActive
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        Thread.sleep(700)
        val playing = audio.isMusicActive
        // Pressing play with nothing to play does nothing, and Android doesn't say so.
        return when {
            value.trim().lowercase() == "pause" -> if (playing) "Something is still playing." else if (before) "Paused." else "Nothing was playing."
            playing -> "Something is playing now."
            else -> "Nothing is playing. Open the app the user wants and start it there."
        }
    }
}
