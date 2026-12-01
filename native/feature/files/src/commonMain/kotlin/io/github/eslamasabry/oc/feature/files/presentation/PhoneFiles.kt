package io.github.eslamasabry.oc.feature.files.presentation

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Multibinds
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef

/**
 * Only the saved built-in phone owner can turn a server path into this phone's shared-storage file.
 */
public interface PhoneFiles {
    public suspend fun available(ref: ConversationRef, path: String): Boolean

    public suspend fun open(ref: ConversationRef, path: String, install: Boolean): Outcome<Unit>
}

/**
 * Copies one file between this phone's storage and a project the saved built-in phone owner holds, through Android's
 * own pickers. The bytes stream: the viewer's preview limit does not apply. Every path is checked again by the port.
 */
public interface PhoneFileTransfer {
    public suspend fun canSave(ref: ConversationRef, path: String): Boolean

    /** Asks where to save [path], then copies it there. False: the person left the picker. */
    public suspend fun saveToPhone(ref: ConversationRef, path: String): Outcome<Boolean>

    public suspend fun canAdd(ref: ConversationRef, folder: String): Boolean

    /** Asks for a file, then copies it into [folder] ("" is the project's top). Its name there; null when cancelled. */
    public suspend fun addFromPhone(ref: ConversationRef, folder: String): Outcome<String?>
}

/** Permission checks happen only for a project the person opened in shared storage. */
public interface ProjectStorageAccess {
    public suspend fun blocked(ref: ConversationRef): Boolean

    public suspend fun request(ref: ConversationRef): Outcome<Unit>
}

@ContributesTo(AppScope::class)
public interface PhoneFilesBindings {
    @Multibinds(allowEmpty = true) public val phoneFiles: Set<PhoneFiles>
    @Multibinds(allowEmpty = true) public val phoneTransfers: Set<PhoneFileTransfer>
    @Multibinds(allowEmpty = true) public val projectStorageAccess: Set<ProjectStorageAccess>
}
