package dev.agentphone

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.Telephony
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
        val named = matches.values.flatten().toSet()
        val whatsApp = try {
            names(context, "vnd.android.cursor.item/vnd.com.whatsapp.profile").map { it.trim() }.filter { it in named }.distinct()
        } catch (e: RuntimeException) {
            emptyList()
        }
        return "People in the user's contacts whose names fit words in the command: " +
            matches.entries.joinToString("; ") { (word, people) -> "\"$word\" fits ${people.joinToString(", ")}" } +
            ". If the command means a person and more than one fits, ask which one before opening or sending anything. " +
            "Ignore this for words that are not meant as a name." +
            if (whatsApp.isEmpty()) "" else " On WhatsApp: ${whatsApp.joinToString()}. If the user didn't say which app to use and these notes don't settle it, WhatsApp is the likelier one for them."
    }

    /** Whether a contact has exactly this name. */
    fun has(context: Context, name: String) = allowed(context) && try {
        names(context).any { it.trim().equals(name, ignoreCase = true) }
    } catch (e: RuntimeException) {
        false
    }

    /** The names of everyone with an entry of this [kind], such as those WhatsApp adds. */
    private fun names(context: Context, kind: String): List<String> {
        val found = mutableListOf<String>()
        context.contentResolver.query(ContactsContract.Data.CONTENT_URI, arrayOf(ContactsContract.Data.DISPLAY_NAME_PRIMARY), "${ContactsContract.Data.MIMETYPE} = ?", arrayOf(kind), null)?.use { rows ->
            while (rows.moveToNext()) rows.getString(0)?.let { found += it }
        }
        return found
    }

    private fun names(context: Context): List<String> {
        val column = ContactsContract.Contacts.DISPLAY_NAME_PRIMARY
        val found = mutableListOf<String>()
        context.contentResolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(column), null, null, null)?.use { rows ->
            while (rows.moveToNext()) rows.getString(0)?.let { found += it }
        }
        return found
    }

    class Number(val contact: Long, val digits: String, val mobile: Boolean, val preferred: Boolean, val kind: String = "")

    /**
     * Opens a chat with exactly this contact, with the words already in the box. It sends nothing. The number
     * goes to the app and not to the model. Returns the app's package, if it is known.
     */
    fun write(context: Context, name: String, app: String, text: String): String? {
        if (!allowed(context)) throw ToolError("Thumbless can't see the contacts. Open the app and find the chat there.")
        val intent = when (app) {
            "texts" -> Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", one(numbers(context, name), name).digits, null)).putExtra("sms_body", text)
            "whatsapp" -> Intent(Intent.ACTION_VIEW, Uri.parse("whatsapp://send").buildUpon().appendQueryParameter("phone", one(onWhatsApp(context, name), name).digits).appendQueryParameter("text", text).build())
                .setPackage("com.whatsapp")
            else -> throw ToolError("app must be texts or whatsapp.")
        }
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            return intent.`package` ?: Telephony.Sms.getDefaultSmsPackage(context)
        } catch (e: ActivityNotFoundException) {
            throw ToolError("That app can't be opened this way. Open it and find the chat there.")
        }
    }

    /** Opens a contact's card, or the dialler with their number in it. It calls nobody. Returns which number that is, such as home. */
    fun show(context: Context, name: String, dial: Boolean, kind: String = ""): String {
        var ringing = ""
        if (!allowed(context)) throw ToolError("Thumbless can't see the contacts. Open the app and find them there.")
        val intent = if (dial) Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", toCall(numbers(context, name), name, kind).also { ringing = it.kind.lowercase() }.digits, null)) else {
            val found = mutableListOf<Uri>()
            context.contentResolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.LOOKUP_KEY, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY), null, null, null)?.use { rows ->
                while (rows.moveToNext()) if (rows.getString(2)?.trim().equals(name.trim(), ignoreCase = true)) found += ContactsContract.Contacts.getLookupUri(rows.getLong(0), rows.getString(1))
            }
            if (found.size != 1) throw ToolError(if (found.isEmpty()) "Nobody in the contacts is called exactly “$name”." else "Two contacts are called “$name”. Open the contacts and check which one is meant.")
            Intent(Intent.ACTION_VIEW, found[0])
        }
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        } catch (e: ActivityNotFoundException) {
            throw ToolError("That can't be opened this way. Open the contacts and find them there.")
        }
        return ringing
    }

    /** The number that is plainly meant. Two people, or two numbers and no telling which, is not for us to settle. */
    fun one(found: List<Number>, name: String): Number {
        if (found.isEmpty()) throw ToolError("There is no number for exactly “$name” there. Open the app and look for them.")
        if (found.distinctBy { it.contact }.size > 1) throw ToolError("Two contacts are called “$name”. Open the app and check which one is meant.")
        val numbers = distinct(found)
        return numbers.singleOrNull() ?: numbers.singleOrNull { it.preferred } ?: numbers.singleOrNull { it.mobile }
            ?: throw ToolError("“$name” has several numbers. Open the app and use the chat that is already there.")
    }

    /** The number to call. With more than one, which it is gets settled by the user, since a call rings somewhere. */
    fun toCall(found: List<Number>, name: String, kind: String): Number {
        val numbers = distinct(found)
        if (numbers.size <= 1 || found.distinctBy { it.contact }.size > 1) return one(found, name)
        val plain = numbers.map { it.kind.ifEmpty { "other" } }
        // Two mobiles can only be told apart by their last digits.
        val kinds = plain.mapIndexed { i, one -> if (plain.count { it.equals(one, ignoreCase = true) } == 1) one else "$one ending ${numbers[i].digits.filter(Char::isDigit).takeLast(3)}" }
        return numbers.filterIndexed { i, _ -> kind.isNotBlank() && kinds[i].equals(kind.trim(), ignoreCase = true) }.singleOrNull()
            ?: throw ToolError("“$name” has several numbers: ${kinds.joinToString()}. If the user said which, give it as number. Otherwise ask them.")
    }

    /** The same number is often saved twice, written differently, with only one of them marked. */
    private fun distinct(found: List<Number>) = found.groupBy { it.digits.filter(Char::isDigit).takeLast(9) }.values.map { same ->
            Number(same[0].contact, same.maxBy { it.digits.length }.digits, same.any { it.mobile }, same.any { it.preferred }, same.firstOrNull { it.kind.isNotEmpty() }?.kind.orEmpty())
        }

    private fun numbers(context: Context, name: String): List<Number> = rows(
        context, Phone.CONTENT_URI, arrayOf(Phone.CONTACT_ID, Phone.NUMBER, Phone.TYPE, Phone.IS_SUPER_PRIMARY, Phone.DISPLAY_NAME_PRIMARY, Phone.LABEL), null, name,
    ) { Number(it.getLong(0), it.getString(1).orEmpty(), it.getInt(2) == Phone.TYPE_MOBILE, it.getInt(3) != 0, Phone.getTypeLabel(context.resources, it.getInt(2), it.getString(5)).toString()) }

    /** WhatsApp marks the contacts that use it, with their number as it knows it. */
    private fun onWhatsApp(context: Context, name: String): List<Number> = rows(
        context, ContactsContract.Data.CONTENT_URI, arrayOf(ContactsContract.Data.CONTACT_ID, ContactsContract.Data.DATA1, ContactsContract.Data.MIMETYPE, ContactsContract.Data.IS_SUPER_PRIMARY, ContactsContract.Data.DISPLAY_NAME_PRIMARY),
        "vnd.android.cursor.item/vnd.com.whatsapp.profile", name,
    ) { Number(it.getLong(0), it.getString(1).orEmpty().substringBefore('@').filter(Char::isDigit), mobile = false, preferred = false) }

    private fun rows(context: Context, from: Uri, columns: Array<String>, kind: String?, name: String, read: (Cursor) -> Number): List<Number> {
        val found = mutableListOf<Number>()
        val only = if (kind == null) null else "${ContactsContract.Data.MIMETYPE} = ?"
        context.contentResolver.query(from, columns, only, kind?.let { arrayOf(it) }, null)?.use { rows ->
            while (rows.moveToNext()) if (rows.getString(4)?.trim().equals(name.trim(), ignoreCase = true)) found += read(rows)
        }
        return found.filter { it.digits.isNotEmpty() }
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
