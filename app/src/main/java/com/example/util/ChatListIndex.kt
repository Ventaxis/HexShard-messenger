package com.example.util

/**
 * Pure index math for the chat message LazyColumn.
 *
 * The list is NOT a flat message array: it starts with the "load earlier" slot
 * and every calendar-day group adds one date-header item before its messages.
 * [indexOf] converts (group, position-in-group) into the real LazyColumn item
 * index so "tap a reply card -> scroll to the original message" lands exactly
 * on the target bubble.
 */
object ChatListIndex {

    /**
     * @param groupSizes message count of every date group, in list order
     * @param targetGroup index of the group that contains the message
     * @param positionInGroup index of the message inside that group
     * @param hasLoadEarlierSlot true when the list starts with the load-earlier item
     * @return LazyColumn item index, or -1 when the inputs are out of range
     */
    fun indexOf(
        groupSizes: List<Int>,
        targetGroup: Int,
        positionInGroup: Int,
        hasLoadEarlierSlot: Boolean = true
    ): Int {
        if (targetGroup < 0 || targetGroup >= groupSizes.size) return -1
        if (positionInGroup < 0 || positionInGroup >= groupSizes[targetGroup]) return -1
        var index = if (hasLoadEarlierSlot) 1 else 0
        for (g in 0 until targetGroup) index += 1 + groupSizes[g]
        return index + 1 + positionInGroup
    }
}
