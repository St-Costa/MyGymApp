package com.mygymapp.ui.screen.routinelist

/**
 * One section of the routine list, in display order. [day] is the weekday a dropped routine
 * would move to, or null for sections that are not a valid target (Unassigned, the fixed
 * daily routine, inactive routines). [top] is the section header's top in root coordinates,
 * or null when that header is not currently laid out (scrolled away).
 */
internal data class DropSection(val day: String?, val top: Float?)

/**
 * The weekday under a dragged card whose vertical centre is at [centerY]. A section spans from
 * its header's top to the next header's top, so the dragged card's own placeholder belongs to
 * the section it sits in: moving it there pushes the next header down and the choice is stable.
 * Above every visible header the card is in the section just before the first visible one.
 */
internal fun dropTargetDay(sections: List<DropSection>, centerY: Float): String? {
    val visible = sections.withIndex().filter { it.value.top != null }
    if (visible.isEmpty()) return null
    val hit = visible.lastOrNull { it.value.top!! <= centerY }
    val index = hit?.index ?: (visible.first().index - 1)
    return sections.getOrNull(index)?.day
}
