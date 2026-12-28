package dev.agentphone

import android.app.AlarmManager
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.AlarmClock
import android.provider.Settings
import android.view.KeyEvent
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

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

    /** What the switch a page is about is called, for pages that have more than one. */
    private val SWITCHES = mapOf(
        "wifi" to "wi.?fi|wlan", "bluetooth" to "bluetooth", "airplane_mode" to "airplane|aeroplane|flight", "hotspot" to "hotspot",
        "dark_theme" to "dark", "night_light" to "night|eye comfort", "do_not_disturb" to "disturb", "battery_saver" to "saver|saving",
        "location" to "location",
    ).mapValues { Regex(it.value, RegexOption.IGNORE_CASE) }

    /** Whether a switch called this is the page's own one. The whole name counts: “Wi-Fi calling” is something else. */
    private fun named(page: String, label: String): Boolean {
        val name = label.substringBefore(" | ").substringBefore(',').trim(' ', '.')
        return SWITCHES[page]?.let { Regex("((use|turn on|do not|wi.?fi|battery|power|mobile|portable|extreme) )*(${it.pattern})( (mode|theme|light|shield|saver|comfort))?", RegexOption.IGNORE_CASE).matches(name) } == true
    }

    fun hasSwitch(page: String) = page in SWITCHES

    private fun onWifi(context: Context): Boolean {
        val network = context.getSystemService(ConnectivityManager::class.java)
        return network.getNetworkCapabilities(network.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    /** Whether the thing really is on, where Android says. A switch on screen can lag behind, or spring back. */
    fun isOn(context: Context, page: String): Boolean? {
        fun global(name: String) = Settings.Global.getInt(context.contentResolver, name, 0) != 0
        return when (page) {
            // Android 17's own switch only disconnects and leaves the radio on, so "enabled" alone says little.
            "wifi" -> if (!context.getSystemService(WifiManager::class.java).isWifiEnabled) false else if (onWifi(context)) true else null
            "airplane_mode" -> global(Settings.Global.AIRPLANE_MODE_ON)
            "bluetooth" -> context.getSystemService(BluetoothManager::class.java).adapter?.isEnabled == true
            "dark_theme" -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            "do_not_disturb" -> context.getSystemService(NotificationManager::class.java).currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
            "battery_saver" -> context.getSystemService(PowerManager::class.java).isPowerSaveMode
            "location" -> context.getSystemService(LocationManager::class.java).isLocationEnabled
            else -> null
        }
    }

    /** The page a switch with this name belongs to, so that its real state can be checked. Null unless it is plainly one of them. */
    fun pageOf(label: String): String? {
        return SWITCHES.keys.filter { named(it, label) }.singleOrNull()
    }

    /** Which of the switches called [labels] turns the thing on [page] on, or null if that isn't plain. */
    fun switchFor(page: String, labels: List<String>): Int? {
        return labels.indices.filter { named(page, labels[it]) }.singleOrNull() ?: labels.indices.singleOrNull()?.takeIf { labels[0].isBlank() }
    }

    /** How full the battery is, and whether it is charging. */
    fun battery(context: Context): Pair<Int, Boolean> =
        context.getSystemService(BatteryManager::class.java).let { it.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) to it.isCharging }

    /** How the phone is set just now, so a question about it needs no looking around. */
    fun state(context: Context): String {
        fun on(page: String) = if (isOn(context, page) == true) "on" else "off"
        val (charge, charging) = battery(context)
        val audio = context.getSystemService(AudioManager::class.java)
        val alarm = context.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime
        return listOfNotNull(
            "battery $charge%${if (charging) ", charging" else ""}",
            "airplane mode ${on("airplane_mode")}",
            "Wi-Fi " + when (isOn(context, "wifi")) { true -> "connected"; false -> "off"; null -> "not connected" },
            "Bluetooth ${on("bluetooth")}",
            "dark theme ${on("dark_theme")}",
            "do not disturb ${on("do_not_disturb")}",
            "ringer " + when (audio.ringerMode) { AudioManager.RINGER_MODE_SILENT -> "silent"; AudioManager.RINGER_MODE_VIBRATE -> "on vibrate"; else -> "on" },
            "media volume ${audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}%",
            alarm?.let { "next alarm " + DateTimeFormatter.ofPattern("EEEE HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(it)) },
        ).joinToString()
    }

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

    /** Does it, and says what is known about how it went. [Done.sure] is whether that is just what was asked for. */
    class Done(val note: String, val sure: Boolean = true)

    fun control(context: Context, what: String, value: String, label: String): Done = when (what) {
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

    private fun clock(context: Context, intent: Intent, label: String): Done {
        if (label.isNotBlank()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label.take(80))
        try {
            context.startActivity(intent.putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            throw ToolError("The clock app here can't be asked directly. Open it instead.")
        } catch (e: SecurityException) {
            throw ToolError("The clock app here can't be asked directly. Open it instead.")
        }
        return Done("The clock app took it. If its screen is open and shows something to confirm, do that; otherwise it is set.")
    }

    fun onOff(value: String) = when (value.trim().lowercase()) {
        "on" -> true
        "off" -> false
        else -> throw ToolError("value must be on or off.")
    }

    private fun torch(context: Context, on: Boolean): Done {
        val cameras = context.getSystemService(CameraManager::class.java)
        try {
            val light = cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it)[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true }
                ?: throw ToolError("This phone has no torch.")
            cameras.setTorchMode(light, on)
        } catch (e: CameraAccessException) {
            throw ToolError("The torch can't be used right now, perhaps because the camera is open.")
        }
        return Done("The torch is ${if (on) "on" else "off"}.")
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

    private fun volume(context: Context, value: String): Done {
        val audio = context.getSystemService(AudioManager::class.java)
        val most = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val wanted = level(value, audio.getStreamVolume(AudioManager.STREAM_MUSIC), most)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, wanted, AudioManager.FLAG_SHOW_UI)
        return Done("The media volume is now ${audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / most}%. The ringer and alarms have their own, under open_settings sound.", sure = audio.getStreamVolume(AudioManager.STREAM_MUSIC) == wanted) // Android caps it for headphones.
    }

    private fun media(context: Context, value: String): Done {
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
            value.trim().lowercase() == "pause" -> if (playing) Done("Something is still playing.", sure = false) else if (before) Done("Paused.") else Done("Nothing was playing.", sure = false)
            playing -> Done("Something is playing now.", sure = key == KeyEvent.KEYCODE_MEDIA_PLAY) // Nothing says whether the track changed.
            else -> Done("Nothing is playing. Open the app the user wants and start it there.", sure = false)
        }
    }
}
