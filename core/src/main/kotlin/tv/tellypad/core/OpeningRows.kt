package tv.tellypad.core

/** Home with rows that open: each shows a few cards, and the rest are on a page past the end of it. */
object OpeningRows {
    /** How many cards fit across the TV. */
    const val AT_ONCE = 6

    /** How many things saved for later a row has, as its page has room for them. The rest are behind **See all**. */
    const val MAX_LATER = 30

    /** The start of [cards], and the rest, which there's none of if it'd be a page for only one. */
    fun <T> split(cards: List<T>): Pair<List<T>, List<T>> =
        if (cards.size <= AT_ONCE + 1) cards to emptyList() else cards.take(AT_ONCE) to cards.drop(AT_ONCE)
}
