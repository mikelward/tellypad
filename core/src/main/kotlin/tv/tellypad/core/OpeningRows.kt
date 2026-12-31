package tv.tellypad.core

/** Home with rows that open: each shows a few cards, then More, which opens the rest underneath. */
object OpeningRows {
    /** How many cards fit across the TV. More comes after them, part of it showing. */
    const val AT_ONCE = 6

    /** How many things saved for later a row has, as an open one shows them all at once. The rest are behind **See all**. */
    const val MAX_LATER = 30

    /** The start of [cards], and the rest, which there's none of if they'd only take the place of More. */
    fun <T> split(cards: List<T>): Pair<List<T>, List<T>> =
        if (cards.size <= AT_ONCE + 1) cards to emptyList() else cards.take(AT_ONCE) to cards.drop(AT_ONCE)

    /** Tells the More of [section] from everything else on Home. */
    fun moreKey(section: HomeSection): String = "more:$section"
}
