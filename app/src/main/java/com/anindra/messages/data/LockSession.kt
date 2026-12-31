package com.anindra.messages.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * How long one successful app-lock check lasts (#354 follow-up).
 *
 * The prompt used to run in `setContent`, so every activity the app created
 * asked again: each cold start, each share, and — after bubbles landed — each
 * time a bubble opened. The reporter called it "too many fingerprint
 * interrupts" and suggested unlocking "once until screen lock", which is also
 * where the security boundary actually is: once the screen is off, the phone is
 * out of the owner's hands again.
 *
 * Process-wide and deliberately not persisted: a process restart re-asks, so a
 * kill of the app never leaves it unlocked on disk.
 */
object LockSession {

    @Volatile
    private var unlocked = false

    fun isUnlocked(): Boolean = unlocked

    /** The owner proved it is them: the session holds until the screen goes off.
     *  Named for the session rather than for a lock — it is a flag, not a
     *  critical section, and `unlock()` read as one to every tool that looks. */
    fun grant() {
        unlocked = true
    }

    /** Called when the screen goes off, and by anything that invalidates the
     *  session. */
    fun clear() {
        unlocked = false
    }
}

/**
 * Whether a window may show its content right now (#354 follow-up).
 *
 * Read twice per window — once when it is built, and again on every resume — so
 * the rule lives in one place instead of being re-derived at the second call
 * site. The resume read is what re-arms a window the session ended underneath:
 * `MessagesApplication` locks on `ACTION_SCREEN_OFF`, and an activity that is
 * already on screen is never rebuilt by that, so nothing else would notice.
 */
object AppLockGate {

    fun allowsContent(appLockEnabled: Boolean, sessionUnlocked: Boolean): Boolean =
        !appLockEnabled || sessionUnlocked
}

/**
 * One archive unlock, like [LockSession] but separate: proving yourself for
 * the app lock at launch must not also hand over the archived chats, or the
 * archive lock would never re-ask. Granted on opening Archived (or a sealed
 * row), cleared when Archived is left, and process-wide only — never disk.
 */
object ArchiveLockSession {

    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()

    fun isUnlocked(): Boolean = _unlocked.value

    fun grant() {
        _unlocked.value = true
    }

    fun clear() {
        _unlocked.value = false
    }
}

object ArchiveLockGate {

    /** Whether archived content may be shown without asking again. */
    fun allowsArchived(archiveLockEnabled: Boolean, sessionUnlocked: Boolean): Boolean =
        !archiveLockEnabled || sessionUnlocked

    /** A row in the main list is sealed while the lock is on and this
     *  session has not unlocked: its name and snippet stay hidden. */
    fun isSealed(archived: Boolean, archiveLockEnabled: Boolean, sessionUnlocked: Boolean): Boolean =
        archived && archiveLockEnabled && !sessionUnlocked

    /** Archived chats keep their sender and body out of the shade while
     *  Archive Lock is on, just as App lock redacts every chat (#792). */
    fun hidesNotification(archived: Boolean, archiveLockEnabled: Boolean): Boolean =
        archived && archiveLockEnabled
}
