package com.example

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat
import java.util.Locale

object CallHelper {

    fun callContactOrNumber(context: Context, rawQuery: String): Pair<Boolean, String> {
        val query = rawQuery.trim()
        if (query.isEmpty()) {
            return Pair(false, "No contact name or phone number provided.")
        }

        val cleanedDigits = query.replace(Regex("[\\s\\-()]"), "")
        val resolvedNumber: String?
        val displayTarget: String

        if (cleanedDigits.matches(Regex("^\\+?\\d{3,}$"))) {
            resolvedNumber = cleanedDigits
            displayTarget = cleanedDigits
        } else {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                return Pair(false, "READ_CONTACTS permission is required to search contacts.")
            }
            val match = findBestContactNumber(context, query)
            if (match == null) {
                return Pair(false, "Contact \"$query\" not found.")
            }
            displayTarget = match.first
            resolvedNumber = match.second
        }

        val uri = Uri.parse("tel:${Uri.encode(resolvedNumber)}")
        val hasCallPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        val intent = Intent(
            if (hasCallPermission) Intent.ACTION_CALL else Intent.ACTION_DIAL,
            uri
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        return try {
            context.startActivity(intent)
            if (hasCallPermission) {
                Pair(true, "Calling $displayTarget ($resolvedNumber).")
            } else {
                Pair(true, "Opened dialer for $displayTarget (grant CALL_PHONE for direct calling).")
            }
        } catch (e: Exception) {
            Pair(false, "Unable to place call: ${e.localizedMessage}")
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun answerIncomingCall(context: Context): Pair<Boolean, String> {
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ANSWER_PHONE_CALLS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) {
            return Pair(false, "ANSWER_PHONE_CALLS permission is required to answer calls.")
        }
        return try {
            val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            telecomManager.acceptRingingCall()
            Pair(true, "Answered incoming ringing call.")
        } catch (e: Exception) {
            Pair(false, "Could not answer call: ${e.localizedMessage ?: "no active ringing call"}")
        }
    }

    private fun findBestContactNumber(context: Context, query: String): Pair<String, String>? {
        val target = query.lowercase(Locale.ROOT)
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )

        var startsWithMatch: Pair<String, String>? = null
        var containsMatch: Pair<String, String>? = null

        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            null,
            null,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            if (nameIdx < 0 || numIdx < 0) return null

            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIdx)?.trim().orEmpty()
                val number = cursor.getString(numIdx)?.trim().orEmpty()
                if (name.isEmpty() || number.isEmpty()) continue
                val lowerName = name.lowercase(Locale.ROOT)
                when {
                    lowerName == target -> return Pair(name, number)
                    lowerName.startsWith(target) && startsWithMatch == null ->
                        startsWithMatch = Pair(name, number)
                    lowerName.contains(target) && containsMatch == null ->
                        containsMatch = Pair(name, number)
                }
            }
        }
        return startsWithMatch ?: containsMatch
    }
}
