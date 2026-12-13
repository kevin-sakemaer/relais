package fr.sakemaer.relais.features.messaging.domain

object MessageReactionPolicy {
    fun canAddReactionToMessage(isOutgoing: Boolean): Boolean = !isOutgoing

    fun canToggleReactionPill(isOutgoing: Boolean, currentlyMine: Boolean): Boolean =
        !isOutgoing || currentlyMine
}
