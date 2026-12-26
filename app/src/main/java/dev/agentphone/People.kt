package dev.agentphone

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.util.Log

/**
 * Works out who a command could mean. A list on screen only shows part of the contacts, so the model
 * can't see that there is a second Sam further down. Only names that fit the command leave the phone.
 */
object People {
    fun allowed(context: Context) =
        context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Something to tell the model, or null when no contact fits. */
    fun hint(context: Context, command: String): String? {
        if (!allowed(context)) return null
        val names = try {
            names(context)
        } catch (e: RuntimeException) {
            Log.w("AgentPhone", "Could not read contacts", e)
            return null
        }
        val matches = matches(command, names).ifEmpty { return null }
        return "People in the user's contacts whose names fit words in the command: " +
            matches.entries.joinToString("; ") { (word, people) -> "\"$word\" fits ${people.joinToString(", ")}" } +
            ". If the command means a person and more than one fits, ask which one before opening or sending anything. " +
            "Ignore this for words that are not meant as a name."
    }

    /** Whether a contact has exactly this name. */
    fun has(context: Context, name: String) = allowed(context) && try {
        names(context).any { it.trim().equals(name, ignoreCase = true) }
    } catch (e: RuntimeException) {
        false
    }

    private fun names(context: Context): List<String> {
        val column = ContactsContract.Contacts.DISPLAY_NAME_PRIMARY
        val found = mutableListOf<String>()
        context.contentResolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(column), null, null, null)?.use { rows ->
            while (rows.moveToNext()) rows.getString(0)?.let { found += it }
        }
        return found
    }

    private fun words(text: String) = Regex("[\\p{L}\\p{N}'’-]+").findAll(text).map { it.value.lowercase().removeSuffix("'s").removeSuffix("’s") }.toList()

    fun matches(command: String, names: List<String>): Map<String, List<String>> {
        val said = words(command)
        val people = names.map { it.trim() }.filter { it.isNotEmpty() }.distinct().map { it to words(it) }
        val found = linkedMapOf<String, List<String>>()
        for (word in said.distinct()) {
            if (word.length < 2 || word in COMMON) continue
            val fits = people.filter { word in it.second }
            if (fits.isEmpty()) continue
            // "Sam Lee" settles which Sam, so the others don't matter.
            val best = fits.maxOf { (_, parts) -> parts.count { it in said } }
            found[word] = fits.filter { (_, parts) -> parts.count { it in said } == best }.map { it.first }.sorted().take(8)
        }
        // One entry per group of people: "Sam" and "Lee" both leading to Sam Lee says nothing new.
        return found.entries.distinctBy { it.value }.take(4).associate { it.key to it.value }
    }

    /** Words in ordinary commands that are also in plenty of contact lists ("Home", "Work", "The Garage"). */
    private val COMMON = ("a an and are at be by can do for from go has he her him his home i in is it me message messages my new no not of off on open or " +
        "our out phone please say saying send set she so tell text that the their them then they this to turn up us was we what when where which " +
        "who with work miss missed catch did new unread you your whatsapp slack google call email link page app share").split(" ").toSet()
}
