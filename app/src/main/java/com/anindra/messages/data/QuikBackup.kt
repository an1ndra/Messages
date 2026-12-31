package com.anindra.messages.data

import org.json.JSONException
import org.json.JSONObject
import java.io.PushbackReader
import java.io.Reader

/**
 * Reader for the backup QUIK (formerly QKSMS) writes from *Backup and restore*.
 *
 * The file is a single JSON object, not an array:
 *
 * ```json
 * { "messageCount": 101,
 *   "messages": [ { "type": 1, "address": "+1555444329", "date": 1790279506001,
 *                   "dateSent": 0, "read": true, "status": 0, "body": "…",
 *                   "protocol": 0, "locked": false, "subId": -1 } ] }
 * ```
 *
 * `type` is `Telephony.Sms.TYPE` (1 inbox, 2 sent, …), `read` is a **boolean**
 * where the sms-ie records our importer reads use 0/1, and `serviceCenter` is
 * omitted entirely rather than written as null. Everything else maps straight
 * onto the sms-ie record shape, so the import is a conversion into that
 * format and then the existing import path — one importer, not two.
 *
 * QUIK itself says "Currently, only SMS is supported by Backup and Restore",
 * so there is nothing else in the file to carry over: no MMS, no attachments,
 * no settings, blocked numbers or scheduled messages. This app imports
 * everything the file actually holds, including the flags sms-ie would
 * otherwise lose (read state, sent timestamps, locked).
 */
object QuikBackup {

    /** Format tag recorded in the transfer log. */
    const val FORMAT = "quik"

    /** Cheap shape test: a `messages` array plus the counter QUIK always writes. */
    fun looksLikeQuik(text: String): Boolean {
        val head = text.take(4096)
        return head.contains("\"messages\"") && head.contains("\"messageCount\"")
    }

    /**
     * Streams the `messages` array of a QUIK backup into sms-ie records without
     * materialising the whole file in memory (#780).
     *
     * QUIK writes one pretty-printed JSON object; the existing whole-file
     * `JSONObject` read pushed large backups past the old 64 MB cap or ran the
     * app out of memory. This walks the root object, finds `messages`, and
     * parses one element at a time. Returns the number of records written.
     */
    fun streamRecords(reader: Reader, write: (String) -> Unit): Int {
        val input = PushbackReader(reader, 2)
        skipWhitespace(input)
        if (input.read() != '{'.code) throw JSONException("Not a QUIK backup")
        while (true) {
            skipWhitespace(input)
            var c = input.read()
            if (c < 0) throw JSONException("Truncated QUIK backup")
            if (c == '}'.code) return 0
            if (c == ','.code) continue
            if (c != '"'.code) throw JSONException("Expected a key in QUIK backup")
            val key = readKey(input)
            skipWhitespace(input)
            if (input.read() != ':'.code) throw JSONException("Expected ':' after $key")
            skipWhitespace(input)
            if (key == "messages") {
                if (input.read() != '['.code) throw JSONException("messages must be an array")
                return streamMessages(input, write)
            }
            skipValue(input)
        }
    }

    private fun streamMessages(input: PushbackReader, write: (String) -> Unit): Int {
        skipWhitespace(input)
        var next = input.read()
        if (next < 0) throw JSONException("Truncated messages array")
        if (next == ']'.code) return 0
        input.unread(next)
        var written = 0
        while (true) {
            skipWhitespace(input)
            val open = input.read()
            if (open != '{'.code) throw JSONException("Expected message object")
            val raw = readObject(input, open)
            val message = runCatching { JSONObject(raw) }.getOrNull()
            if (message != null) {
                toRecord(message)?.let {
                    write(it.toString())
                    written++
                }
            }
            skipWhitespace(input)
            next = input.read()
            when (next) {
                ','.code -> continue
                ']'.code -> return written
                else -> throw JSONException("Expected ',' or ']' in messages array")
            }
        }
    }

    private fun readObject(input: PushbackReader, open: Int): String {
        val out = StringBuilder()
        out.append(open.toChar())
        var depth = 1
        var inString = false
        var escaped = false
        while (depth > 0) {
            val c = input.read()
            if (c < 0) throw JSONException("Truncated message object")
            val ch = c.toChar()
            out.append(ch)
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> depth--
                }
            }
        }
        return out.toString()
    }

    private fun readKey(input: PushbackReader): String {
        val key = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) throw JSONException("Truncated QUIK backup key")
            when (c) {
                '"'.code -> return key.toString()
                '\\'.code -> {
                    val escaped = input.read()
                    if (escaped < 0) throw JSONException("Truncated QUIK backup escape")
                    key.append(escaped.toChar())
                }
                else -> key.append(c.toChar())
            }
        }
    }

    private fun skipValue(input: PushbackReader) {
        skipWhitespace(input)
        val c = input.read()
        if (c < 0) throw JSONException("Truncated QUIK backup value")
        when (c) {
            '"'.code -> skipString(input)
            '{'.code, '['.code -> skipContainer(input)
            else -> {
                while (true) {
                    val n = input.read()
                    if (n < 0) return
                    val ch = n.toChar()
                    if (ch.isWhitespace() || ch == ',' || ch == '}' || ch == ']') {
                        input.unread(n)
                        return
                    }
                }
            }
        }
    }

    private fun skipString(input: PushbackReader) {
        var escaped = false
        while (true) {
            val c = input.read()
            if (c < 0) throw JSONException("Truncated QUIK backup string")
            if (escaped) escaped = false
            else if (c == '\\'.code) escaped = true
            else if (c == '"'.code) return
        }
    }

    private fun skipContainer(input: PushbackReader) {
        var depth = 1
        var inString = false
        var escaped = false
        while (depth > 0) {
            val c = input.read()
            if (c < 0) throw JSONException("Truncated QUIK backup")
            val ch = c.toChar()
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{', '[' -> depth++
                    '}', ']' -> depth--
                }
            }
        }
    }

    private fun skipWhitespace(input: PushbackReader) {
        while (true) {
            val c = input.read()
            if (c < 0) return
            if (!c.toChar().isWhitespace() && c != 0xFEFF) {
                input.unread(c)
                return
            }
        }
    }

    /**
     * Converts a QUIK backup into sms-ie v2 records, one JSON object per line.
     *
     * Returns the number of records written. Records that cannot be read are
     * skipped rather than aborting the file, the way every other importer here
     * behaves: one damaged message should cost that message.
     */
    fun toRecords(objectJson: JSONObject, write: (String) -> Unit): Int {
        val messages = objectJson.optJSONArray("messages") ?: return 0
        var written = 0
        for (i in 0 until messages.length()) {
            val message = messages.optJSONObject(i) ?: continue
            val record = toRecord(message) ?: continue
            write(record.toString())
            written++
        }
        return written
    }

    /** One QUIK message as an sms-ie-shaped record, or null when unusable. */
    fun toRecord(message: JSONObject): JSONObject? {
        val address = message.optString("address").trim()
        if (address.isEmpty()) return null
        val date = message.optLong("date", 0L)
        if (date <= 0L) return null
        // QUIK's backup walks every Realm Message, including MMS rows whose
        // text lives in parts it does not export; their body is empty. Skipping
        // them avoids rendering a chat full of blank bubbles (#780).
        val body = message.optString("body")
        if (body.isBlank()) return null
        return JSONObject().apply {
            put("address", address)
            put("body", body)
            put("date", date)
            // QUIK stores read as a boolean; sms-ie uses 0/1.
            put("read", if (message.optBoolean("read", false)) 1 else 0)
            put("type", message.optInt("type", Type.INBOX))
            message.optLong("dateSent", 0L).takeIf { it > 0L }?.let { put("date_sent", it) }
            if (message.optBoolean("locked", false)) put("locked", 1)
        }
    }

    /** `Telephony.Sms.TYPE` values QUIK writes. */
    object Type {
        const val INBOX = 1
        const val SENT = 2
    }
}
