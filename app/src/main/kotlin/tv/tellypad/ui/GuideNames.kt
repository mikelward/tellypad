package tv.tellypad.ui

import androidx.annotation.StringRes
import tv.tellypad.R
import tv.tellypad.core.AustralianGuide
import tv.tellypad.core.AustrianGuide
import tv.tellypad.core.GermanGuide
import tv.tellypad.core.ListedGuide
import tv.tellypad.core.NewZealandGuide
import tv.tellypad.core.PbsGuide
import tv.tellypad.core.UkGuide

/** What to call a guide the user can add. */
@get:StringRes
val ListedGuide.title: Int
    get() = when (this) {
        UkGuide -> R.string.guide_uk
        AustralianGuide -> R.string.guide_australia
        AustrianGuide -> R.string.guide_austria
        GermanGuide -> R.string.guide_germany
        NewZealandGuide -> R.string.guide_new_zealand
        PbsGuide -> R.string.guide_pbs
        else -> error("No name for the guide $id")
    }

/** Whose channels it has. */
@get:StringRes
val ListedGuide.about: Int
    get() = when (this) {
        UkGuide -> R.string.guide_uk_about
        AustralianGuide -> R.string.guide_australia_about
        AustrianGuide -> R.string.guide_austria_about
        GermanGuide -> R.string.guide_germany_about
        NewZealandGuide -> R.string.guide_new_zealand_about
        PbsGuide -> R.string.guide_pbs_about
        else -> error("No description for the guide $id")
    }
