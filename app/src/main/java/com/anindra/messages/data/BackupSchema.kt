package com.anindra.messages.data

import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * Which build's schema a backup file was written with.
 *
 * The schema only ever moves forward, so a backup can be *older* than the app
 * (SQLite upgrades it in place) or *newer* (this build cannot open it at all).
 * Restoring a newer file by swapping it in left the live database unopenable —
 * SQLiteOpenHelper answers with "Can't downgrade database from version 36 to
 * 35" and the app opens on an empty database the next time. The import reads
 * this first: an older or same file is used directly, a newer one goes through
 * the row-wise merge, which knows only the columns it was written against.
 */
object BackupSchema {

    enum class Relation {
        /** Written by an older build; SQLite will run the upgrade ladder. */
        OLDER,

        /** Same schema version as this build. */
        SAME,

        /** Written by a newer build; never opened in place. */
        NEWER,

        /** No version recorded (not a database this app wrote). */
        UNKNOWN
    }

    /** `backupVersion` is the file's `user_version`, or null when unreadable. */
    fun relation(backupVersion: Int?, appVersion: Int): Relation = when {
        backupVersion == null || backupVersion <= 0 -> Relation.UNKNOWN
        backupVersion < appVersion -> Relation.OLDER
        backupVersion > appVersion -> Relation.NEWER
        else -> Relation.SAME
    }

    /** Whether the file can become the live database as-is. */
    fun importsDirectly(relation: Relation): Boolean = relation != Relation.NEWER

    /**
     * The file's `user_version`, or null when it cannot be read.
     *
     * Read-only: this must never create, migrate or otherwise touch the file.
     */
    fun read(file: File): Int? = runCatching {
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
            .use { it.version }
    }.getOrNull()
}
