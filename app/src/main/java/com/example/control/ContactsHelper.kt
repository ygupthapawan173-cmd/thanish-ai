package com.example.control

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat

data class ContactMatch(val displayName: String, val phoneNumber: String)

class ContactsHelper(private val context: Context) {

    fun hasPermission(): Boolean = ContextCompat.checkSelfPermission(
        context, Manifest.permission.READ_CONTACTS
    ) == PackageManager.PERMISSION_GRANTED

    fun findContacts(nameQuery: String, limit: Int = 5): List<ContactMatch> {
        val cleanQuery = nameQuery.trim()
        if (cleanQuery.isEmpty() || !hasPermission()) return emptyList()

        val matches = LinkedHashMap<String, ContactMatch>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$cleanQuery%"),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext() && matches.size < limit) {
                val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty().trim() else ""
                val num = if (numIdx >= 0) cursor.getString(numIdx).orEmpty().filter { it.isDigit() || it == '+' } else ""
                if (name.isNotEmpty() && num.isNotEmpty()) {
                    matches.putIfAbsent("$name|$num", ContactMatch(name, num))
                }
            }
        }
        return matches.values.toList()
    }

    /** Exact, unique contact selection for side-effecting voice commands. */
    internal fun exactContact(name: String): ContactMatch? {
        if (!hasPermission() || name.isBlank() || name.length > 80) return null
        val phone = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val nameCol = ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
        val numberCol = ContactsContract.CommonDataKinds.Phone.NUMBER
        val found = linkedMapOf<String, ContactMatch>()
        return runCatching {
            context.contentResolver.query(phone,arrayOf(nameCol,numberCol),"$nameCol = ? COLLATE NOCASE",
                arrayOf(name),null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val label = cursor.getString(0).orEmpty()
                    val number = cursor.getString(1).orEmpty().filter { it in '0'..'9' || it == '+' }
                    if (number.matches(Regex("\\+?[0-9]{7,15}"))) found[number]=ContactMatch(label,number)
                    if (found.size > 1) return null
                }
            }
            found.values.singleOrNull()
        }.getOrNull()
    }

    /** Match exactly one contact and matching WhatsApp call data row. */
    internal fun whatsappCallData(number: String, video: Boolean): Pair<android.net.Uri,String>? {
        if (!hasPermission() || !number.matches(Regex("\\+?[0-9]{7,15}"))) return null
        val lookup = android.net.Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI,android.net.Uri.encode(number))
        val ids = linkedSetOf<Long>()
        val mime = if (video) "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
            else "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
        return runCatching {
            context.contentResolver.query(lookup,arrayOf(ContactsContract.PhoneLookup._ID),null,null,null)?.use { cursor ->
                while(cursor.moveToNext()) {
                    ids.add(cursor.getLong(0))
                    if(ids.size>1) return null
                }
            }
            val id = ids.singleOrNull() ?: return null
            val uri = ContactsContract.Data.CONTENT_URI
            val matches = linkedSetOf<Long>()
            context.contentResolver.query(uri,arrayOf(ContactsContract.Data._ID),
                ContactsContract.Data.CONTACT_ID + " = ? AND " + ContactsContract.Data.MIMETYPE + " = ?",
                arrayOf(id.toString(),mime),null)?.use { cursor ->
                while(cursor.moveToNext()) {
                    matches.add(cursor.getLong(0))
                    if(matches.size>1) return null
                }
            }
            matches.singleOrNull()?.let { android.content.ContentUris.withAppendedId(uri,it) to mime }
        }.getOrNull()
    }

    fun resolvePhoneOrName(input: String): ContactMatch? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.count { it.isDigit() } >= 7) {
            return ContactMatch(trimmed, trimmed.filter { it.isDigit() || it == '+' })
        }
        return findContacts(trimmed, limit = 1).firstOrNull()
    }
}
