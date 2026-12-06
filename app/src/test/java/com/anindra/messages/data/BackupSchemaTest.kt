package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A backup is written by one build and restored by another.
 *
 * The schema only moves forward: an older file is upgraded in place, a newer one
 * cannot be opened at all. Swapping a newer file in made the live database
 * unopenable — "Can't downgrade database from version 36 to 35" — which is the
 * shape of the "my backup was rejected" reports (#604). The import has to know
 * the direction before it touches anything.
 */
class BackupSchemaTest {

    @Test
    fun anOlderBackupIsUpgradedNotRejected() {
        assertEquals(
            BackupSchema.Relation.OLDER,
            BackupSchema.relation(backupVersion = 33, appVersion = 35)
        )
        assertTrue(
            "v1.0.33's database must still restore into this build",
            BackupSchema.importsDirectly(BackupSchema.Relation.OLDER)
        )
    }

    @Test
    fun aNewerBackupIsNeverOpenedInPlace() {
        assertEquals(
            BackupSchema.Relation.NEWER,
            BackupSchema.relation(backupVersion = 36, appVersion = 35)
        )
        assertFalse(
            "opening it throws and leaves the app on an unreadable database",
            BackupSchema.importsDirectly(BackupSchema.Relation.NEWER)
        )
    }

    @Test
    fun theSameSchemaIsUsedDirectly() {
        assertEquals(
            BackupSchema.Relation.SAME,
            BackupSchema.relation(backupVersion = 35, appVersion = 35)
        )
        assertTrue(BackupSchema.importsDirectly(BackupSchema.Relation.SAME))
    }

    @Test
    fun aFileWithoutAVersionIsNotTreatedAsNewer() {
        // A plain SQLite file with no user_version (or an unreadable header) is
        // what the import saw before this check existed; keep that behaviour and
        // let the swap's own validation decide.
        listOf(null, 0, -1).forEach { version ->
            assertEquals(
                BackupSchema.Relation.UNKNOWN,
                BackupSchema.relation(backupVersion = version, appVersion = 35)
            )
            assertTrue(
                "unknown must not be refused as newer ($version)",
                BackupSchema.importsDirectly(BackupSchema.Relation.UNKNOWN)
            )
        }
    }
}
