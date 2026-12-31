package com.scrcpy.remote.wear

import com.scrcpy.remote.watch.RemoteShortcut
import com.scrcpy.remote.watch.ShortcutKind
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A button around the time. */
internal sealed interface RingPlace {
    data class App(val shortcut: RemoteShortcut) : RingPlace
    data object Messages : RingPlace

    /** The phone's screen. */
    data object Screen : RingPlace

    /** An app that plays without being a shortcut. */
    data object Playing : RingPlace

    /** Leads to the places that are not around the time. */
    data object More : RingPlace

    /** Never around the time. */
    data object Settings : RingPlace
}

/** What makes a button stand out. */
internal class RingNews(
    /** The shortcut that plays. */
    val playing: String?,
    /** For today. */
    val hasTicket: Boolean,
    val unread: Boolean,
)

/** The home page of the app and the tile show the same thing, both drawn from here. */
internal class PlaceRing(val around: List<RingPlace>, val more: List<RingPlace>) {
    /** The colour of the circle around [place], or null when it has nothing new. */
    fun haloOf(place: RingPlace, news: RingNews): RemoteAccent? = when (place) {
        is RingPlace.App -> when {
            place.shortcut.id == news.playing -> RemoteAccent.of(place.shortcut.kind)
            news.hasTicket && place.shortcut.kind == ShortcutKind.SNCF -> RemoteAccent.REMOTE
            else -> null
        }
        RingPlace.Messages -> RemoteAccent.REMOTE.takeIf { news.unread }
        RingPlace.Playing -> RemoteAccent.REMOTE
        RingPlace.Screen, RingPlace.Settings -> null
        RingPlace.More -> more.firstNotNullOfOrNull { haloOf(it, news) }
    }

    companion object {
        /** With more of them, they would be too small and too close to each other. */
        const val MAX = 6

        /** Messages come before the last shortcuts, so as to be among the first five. */
        private const val BEFORE_MESSAGES = 4

        /** In dp, as [MARGIN] around the ring. */
        const val BUTTON = 48f
        private const val MARGIN = 4f

        fun of(shortcuts: List<RemoteShortcut>, hasMessages: Boolean, otherPlays: Boolean): PlaceRing {
            val apps = shortcuts.map { RingPlace.App(it) }
            val all = buildList {
                addAll(apps.take(BEFORE_MESSAGES))
                if (hasMessages) add(RingPlace.Messages)
                addAll(apps.drop(BEFORE_MESSAGES))
                add(RingPlace.Screen)
                if (otherPlays) add(RingPlace.Playing)
            }
            return PlaceRing(all.take(MAX - 1) + RingPlace.More, all.drop(MAX - 1) + RingPlace.Settings)
        }

        /**
         * How far from the middle of a page of [page] dp button [index] of [count] is, to the right
         * and down: the first one at the top, then clockwise.
         */
        fun offsetOf(index: Int, count: Int, page: Float): Pair<Float, Float> {
            val angle = 2 * PI * index / count - PI / 2
            val radius = (page - BUTTON) / 2 - MARGIN
            return radius * cos(angle).toFloat() to radius * sin(angle).toFloat()
        }
    }
}
