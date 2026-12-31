package com.scrcpy.remote.wear

import com.scrcpy.remote.session.MirrorViewModel
import com.scrcpy.remote.watch.Chat
import com.scrcpy.remote.watch.ChatLine
import com.scrcpy.remote.watch.MediaAction
import com.scrcpy.remote.watch.MediaState
import com.scrcpy.remote.watch.PhoneScreen
import com.scrcpy.remote.watch.RemoteReply
import com.scrcpy.remote.watch.RemoteShortcut
import com.scrcpy.remote.watch.RemoteStatus
import com.scrcpy.remote.watch.ShortcutKind
import com.scrcpy.remote.watch.Ticket
import com.scrcpy.remote.watch.TicketCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class WearRemoteTest {
    private fun messageFor(status: RemoteStatus) =
        RemoteMessage.of(RemoteOutcome.Answered(RemoteReply("0123456789abcdef", status)))

    @Test fun eachSituationHasItsOwnMessage() {
        assertEquals(RemoteMessage.OPENED, messageFor(RemoteStatus.OPENED))
        assertEquals(RemoteMessage.LOCKED, messageFor(RemoteStatus.LOCKED))
        assertEquals(RemoteMessage.NEEDS_TAP, messageFor(RemoteStatus.NEEDS_TAP))
        assertEquals(RemoteMessage.NO_PERMISSION, messageFor(RemoteStatus.NO_PERMISSION))
        assertEquals(RemoteMessage.NOT_FOUND, messageFor(RemoteStatus.NOT_FOUND))
        assertEquals(RemoteMessage.NO_MEDIA, messageFor(RemoteStatus.NO_MEDIA))
        assertEquals(RemoteMessage.NO_MEDIA, messageFor(RemoteStatus.LAST_VIDEO))
        assertEquals(RemoteMessage.NO_MEDIA_ACCESS, messageFor(RemoteStatus.NO_MEDIA_ACCESS))
        assertEquals(RemoteMessage.NO_RESULTS, messageFor(RemoteStatus.NO_RESULTS))
        assertEquals(RemoteMessage.NO_QUEUE, messageFor(RemoteStatus.NO_QUEUE))
        assertEquals(RemoteMessage.NO_CHAPTERS, messageFor(RemoteStatus.NO_CHAPTERS))
        assertEquals(RemoteMessage.DEBUGGING_OFF, messageFor(RemoteStatus.DEBUGGING_OFF))
        assertEquals(RemoteMessage.NO_WIFI, messageFor(RemoteStatus.NO_WIFI))
        assertEquals(RemoteMessage.DONE, messageFor(RemoteStatus.DONE))
        assertEquals(RemoteMessage.NO_BUTTON, messageFor(RemoteStatus.NO_BUTTON))
        assertEquals(RemoteMessage.FAILED, messageFor(RemoteStatus.ERROR))
        assertEquals(RemoteMessage.UNREACHABLE, RemoteMessage.of(RemoteOutcome.Unreachable))
        assertEquals(RemoteMessage.NO_ANSWER, RemoteMessage.of(RemoteOutcome.NoAnswer))
    }

    @Test fun onlySuccessClosesByItself() {
        assertEquals(listOf(RemoteMessage.OPENED, RemoteMessage.DONE), RemoteMessage.entries.filter { it.done })
    }

    private val now = LocalDateTime.of(2026, 12, 29, 14, 0)

    private fun train(day: LocalDate, time: LocalTime?) =
        Ticket("0123456789abcdef", "Paris - Lyon", "", day, time, TicketCode.of(10) { _, _ -> true }!!)

    @Test fun theFaceShowsWhatIsMostUseful() {
        val video = media(true, 0, 0)
        val paused = media(false, 0, 0)
        val today = train(now.toLocalDate(), LocalTime.of(14, 32))
        val soon = 60_000L
        assertEquals(FaceNews.Playing(video), FaceNews.of(video, soon, listOf(today), now))
        assertEquals(FaceNews.Train(today), FaceNews.of(paused, soon, listOf(today), now))
        assertEquals(FaceNews.Playing(paused), FaceNews.of(paused, soon, emptyList(), now))
        assertEquals(FaceNews.Remote, FaceNews.of(paused, 2 * 3_600_000L, emptyList(), now))
        assertEquals(FaceNews.Remote, FaceNews.of(null, soon, emptyList(), now))
        assertEquals("the phone is gone", FaceNews.Remote, FaceNews.of(video, 5 * 3_600_000L, emptyList(), now))
        assertEquals("tomorrow", FaceNews.Remote, FaceNews.of(null, soon, listOf(train(now.toLocalDate().plusDays(1), null)), now))
        assertEquals("on board", FaceNews.Train(today), FaceNews.of(null, soon, listOf(today), now.plusHours(2)))
        assertEquals("arrived", FaceNews.Remote, FaceNews.of(null, soon, listOf(today), now.plusHours(4)))
    }

    @Test fun aNewMessageGoesBeforeWhatPlays() {
        val video = media(true, 0, 0)
        val today = train(now.toLocalDate(), LocalTime.of(14, 32))
        val soon = 60_000L
        val hour = 3_600_000L
        assertEquals(FaceNews.Messages(2), FaceNews.of(video, soon, listOf(today), now, unread = 2, unreadMs = soon))
        assertEquals("not for ever", FaceNews.Playing(video), FaceNews.of(video, soon, listOf(today), now, unread = 2, unreadMs = hour))
        assertEquals(FaceNews.Train(today), FaceNews.of(null, soon, listOf(today), now, unread = 2, unreadMs = hour))
        assertEquals(FaceNews.Messages(2), FaceNews.of(media(false, 0, 0), soon, emptyList(), now, unread = 2, unreadMs = 9 * hour))
        assertEquals("all read", FaceNews.Playing(video), FaceNews.of(video, soon, emptyList(), now, unread = 0, unreadMs = soon))
    }

    @Test fun theUserChoosesWhatComesFirstOnTheFace() {
        val video = media(true, 0, 0)
        val today = train(now.toLocalDate(), LocalTime.of(14, 32))
        val soon = 60_000L
        fun first(choice: FaceFirst, unread: Int = 2, playing: MediaState? = video) =
            FaceNews.of(playing, soon, listOf(today), now, unread, unreadMs = soon, first = choice)
        assertEquals(FaceNews.Playing(video), first(FaceFirst.PLAYING))
        assertEquals(FaceNews.Train(today), first(FaceFirst.TICKET))
        assertEquals(FaceNews.Messages(2), first(FaceFirst.MESSAGES))
        assertEquals("nothing plays", FaceNews.Messages(2), first(FaceFirst.PLAYING, playing = null))
        assertEquals("all read", FaceNews.Playing(video), first(FaceFirst.MESSAGES, unread = 0))
    }

    @Test fun theNotificationsOfAnAppAreKeptAsChosen() {
        val own = AppAlerts().with(ChatButton.MUTE, on = false).copy(buzz = Buzz.SOFT)
        for (alerts in listOf(AppAlerts(), own, AppAlerts(emptySet(), Buzz.NONE))) {
            assertEquals(alerts, AppAlerts.decode(alerts.encode()))
        }
        assertEquals("something else was saved", AppAlerts(emptySet()), AppAlerts.decode("?"))
        val choices = WatchChoices(alerts = mapOf("Messenger" to own))
        assertEquals(own, choices.alertsOf("Messenger"))
        assertEquals(AppAlerts(), choices.alertsOf("WhatsApp"))
    }

    @Test fun whatWasReadHereStaysReadUntilTheNextMessage() {
        fun chat(vararg lines: String) = Chat(
            "00112233445566aa", "WhatsApp", "L\u00E9a", unread = lines.size, canReply = true, canReact = false,
            lines = lines.mapIndexed { index, text -> ChatLine("0123abc$index", 1_000L + index, "L\u00E9a", text) },
        )
        assertEquals(1, ChatBook.save(chat("Coucou")).unread)
        ChatBook.markRead("00112233445566aa")
        // The phone was out of reach, and still counts it.
        assertEquals(0, ChatBook.save(chat("Coucou")).unread)
        ChatBook.saveList(listOf(chat("Coucou")))
        assertEquals(0, ChatBook.chats.value["00112233445566aa"]?.unread)
        assertEquals(2, ChatBook.save(chat("Coucou", "Tu es l\u00E0 ?")).unread)
    }

    @Test fun aTrainIsKnownByWhereItGoes() {
        assertEquals("Lyon", FaceNews.destination("Paris \u2192 Lyon"))
        assertEquals("Lyon", FaceNews.destination("Paris - Lyon"))
        assertEquals("Concert", FaceNews.destination("Concert"))
    }

    @Test fun aLongTitleKeepsItsFirstWordsOnTheFace() {
        assertEquals("Le pain", FaceNews.shortened("Le pain"))
        assertEquals("Le pain", FaceNews.shortened("Le pain, comment le faire"))
        assertEquals("Anticonst\u2026", FaceNews.shortened("Anticonstitutionnellement"))
    }

    @Test fun monogramsStandForTheApp() {
        assertEquals("SC", monogram("SNCF Connect"))
        assertEquals("Cl", monogram("Claude"))
        assertEquals("X", monogram("X"))
        assertEquals("🎵N", monogram("🎵 Notes"))
        assertEquals("?", monogram(" "))
    }

    private fun media(playing: Boolean, positionMs: Long, durationMs: Long) = MediaState(
        app = "Deezer", title = "Titre", artist = "Artiste", playing = playing, positionMs = positionMs,
        durationMs = durationMs, volume = 5, maxVolume = 25, actions = setOf(MediaAction.PLAY_PAUSE),
    )

    @Test fun playbackMovesOnOnlyWhilePlayingAndStopsAtTheEnd() {
        assertEquals(12_000L, positionAt(media(true, 10_000, 60_000), 2_000))
        assertEquals(10_000L, positionAt(media(false, 10_000, 60_000), 2_000))
        assertEquals(60_000L, positionAt(media(true, 59_000, 60_000), 5_000))
        assertEquals(64_000L, positionAt(media(true, 59_000, 0), 5_000))
    }

    @Test fun aTicketStaysInsideTheRoundScreen() {
        for (count in listOf(10, 41, 59, 101, 177)) {
            val side = squareSide(384f, count)
            assertTrue("$count", side >= 1 && side * count <= 384 * 0.7071f)
        }
        assertEquals("the usual SNCF code", 4, squareSide(384f, 59))
    }

    @Test fun aRequestAskedAgainComesFirst() {
        assertEquals(listOf("b", "a", "c"), PromptStore.withLatest(listOf("a", "b", "c"), "b"))
        val many = (1..20).fold(emptyList<String>()) { list, number -> PromptStore.withLatest(list, "$number") }
        assertEquals(PromptStore.MAX_PROMPTS, many.size)
        assertEquals("20", many.first())
    }

    @Test fun smallTurnsOfTheCrownAddUp() {
        val crown = CrownSteps()
        assertEquals(0, crown.add(30f))
        assertEquals(1, crown.add(30f))
        assertEquals(2, crown.add(90f))
    }

    @Test fun theCrownCanBeFasterOrMorePrecise() {
        assertEquals(2, CrownSteps(CrownPace.FAST.pixels).add(48f))
        assertEquals(0, CrownSteps(CrownPace.SLOW.pixels).add(48f))
        assertEquals(CrownPace.SLOW, CrownPace.FAST.following())
    }

    @Test fun turningTheCrownBackForgetsTheRemainder() {
        val crown = CrownSteps()
        assertEquals(0, crown.add(40f))
        assertEquals(-1, crown.add(-50f))
    }

    @Test fun theRingStartsAtTheTopAndGoesClockwise() {
        assertEquals(0f, Ring.fractionAt(0f, -10f), 0.001f)
        assertEquals(0.25f, Ring.fractionAt(10f, 0f), 0.001f)
        assertEquals(0.5f, Ring.fractionAt(0f, 10f), 0.001f)
        assertEquals(0.75f, Ring.fractionAt(-10f, 0f), 0.001f)
    }

    @Test fun draggingPastTheTopStaysAtTheSameEnd() {
        assertEquals(0.4f, Ring.follow(0.3f, 0.4f), 0f)
        assertEquals(1f, Ring.follow(0.95f, 0.02f), 0f)
        assertEquals(0f, Ring.follow(0.05f, 0.97f), 0f)
    }

    @Test fun onlyTheHandleIsDragged() {
        assertTrue(Ring.isOnHandle(95f, 5f, 90f, 0.25f, 24f))
        assertFalse("elsewhere on the ring", Ring.isOnHandle(0f, 90f, 90f, 0.25f, 24f))
        assertFalse("a button inside it", Ring.isOnHandle(60f, 0f, 90f, 0.25f, 40f))
    }

    @Test fun timesAreWrittenLikeOnAPlayer() {
        assertEquals("0:00", clock(-5))
        assertEquals("3:04", clock(184_900))
        assertEquals("1:02:07", clock(3_727_000))
    }

    @Test fun thePageLeavesOutTheBottomOfTheScreen() {
        assertEquals("1080:1440:0:0", WearMirrorDefaults.pageCrop(PhoneScreen(1080, 2400)))
        assertNull("held sideways", WearMirrorDefaults.pageCrop(PhoneScreen(2400, 1080)))
    }

    @Test fun theVideoIsInTheMiddleOfTheTopOfTheScreen() {
        assertEquals("1080:864:0:0", WearMirrorDefaults.videoCrop(PhoneScreen(1080, 2400)))
        assertNull("held sideways", WearMirrorDefaults.videoCrop(PhoneScreen(2400, 1080)))
    }

    private fun video(title: String, playing: Boolean = true) = media(playing, 0, 60_000).copy(title = title)

    private fun VideoPick.tap(now: Long) {
        onTouch(MirrorViewModel.ACTION_DOWN, 300, 300, 720, now)
        onTouch(MirrorViewModel.ACTION_UP, 305, 298, 720, now + 100)
    }

    @Test fun aVideoIsPickedByATap() {
        val pick = VideoPick()
        assertFalse(pick.isPicked(video("Avant"), 0))
        pick.tap(1_000)
        assertFalse("still the one before", pick.isPicked(video("Avant"), 1_500))
        assertFalse("not started yet", pick.isPicked(video("Apr\u00E8s", playing = false), 2_000))
        assertTrue(pick.isPicked(video("Apr\u00E8s"), 3_000))
    }

    @Test fun aPreviewThatPlaysByItselfIsNotPicked() {
        val pick = VideoPick()
        assertFalse(pick.isPicked(null, 0))
        pick.onTouch(MirrorViewModel.ACTION_DOWN, 300, 600, 720, 1_000)
        pick.onTouch(MirrorViewModel.ACTION_UP, 300, 200, 720, 1_300)
        assertFalse(pick.isPicked(video("Aper\u00E7u"), 2_000))
        pick.tap(20_000)
        assertFalse(pick.isPicked(video("Aper\u00E7u"), 20_500))
        assertTrue(pick.isPicked(video("Choisie"), 22_000))
    }

    @Test fun theClockAlwaysHasFourDigits() {
        assertEquals(listOf(1, 0, 0, 9), clockDigits("10:09"))
        assertEquals(listOf(0, 9, 4, 1), clockDigits("9:41"))
        assertEquals(listOf(1, 0, 0, 9), clockDigits("\u0661\u0660:\u0660\u0669"))
        assertEquals(listOf(0, 0, 0, 0), clockDigits(""))
    }

    @Test fun aCrashIsToldWithoutItsMessage() {
        val text = LastCrash.describe(RuntimeException("outer", IllegalStateException("ma recherche")))
        assertTrue(text, text.startsWith("IllegalStateException\nWearRemoteTest."))
        assertFalse(text, "recherche" in text)
    }

    private fun apps(count: Int) =
        (1..count).map { RemoteShortcut("app_$it", if (it == 5) ShortcutKind.SNCF else ShortcutKind.APP, "App $it") }

    @Test fun theRingHasSixPlacesAtMost() {
        val small = PlaceRing.of(apps(4), hasMessages = true, otherPlays = false)
        assertEquals(apps(4).map { RingPlace.App(it) } + RingPlace.Messages + RingPlace.More, small.around)
        assertEquals(listOf(RingPlace.Screen, RingPlace.Settings), small.more)
        val full = PlaceRing.of(apps(5), hasMessages = true, otherPlays = true)
        assertEquals(apps(4).map { RingPlace.App(it) } + RingPlace.Messages + RingPlace.More, full.around)
        assertEquals(listOf(RingPlace.App(apps(5)[4]), RingPlace.Screen, RingPlace.Playing, RingPlace.Settings), full.more)
        val alone = PlaceRing.of(emptyList(), hasMessages = false, otherPlays = false)
        assertEquals(listOf(RingPlace.Screen, RingPlace.More), alone.around)
        assertEquals(listOf(RingPlace.Settings), alone.more)
    }

    @Test fun moreTellsWhatIsNewBehindIt() {
        val ring = PlaceRing.of(apps(5), hasMessages = true, otherPlays = false)
        val quiet = RingNews(playing = null, hasTicket = false, unread = false)
        assertNull(ring.haloOf(RingPlace.More, quiet))
        assertNull(ring.haloOf(RingPlace.Messages, quiet))
        assertEquals(RemoteAccent.REMOTE, ring.haloOf(RingPlace.More, RingNews(null, hasTicket = true, unread = false)))
        assertEquals(RemoteAccent.REMOTE, ring.haloOf(RingPlace.Messages, RingNews(null, hasTicket = false, unread = true)))
    }

    @Test fun theFirstPlaceIsAtTheTop() {
        val (right, down) = PlaceRing.offsetOf(0, 6, page = 200f)
        assertEquals(0f, right, 0.01f)
        assertEquals(-72f, down, 0.01f)
    }

    @Test fun theClockOfTheTileStaysInItsPlace() {
        for (time in listOf("00:00", "10:08", "16:49", "23:59")) {
            val places = digitPlaces(time, 32f)
            assertEquals(clockDigits(time), places.map { it.digit })
            assertEquals(listOf(false, true, true, false), places.map { it.dark })
            // The tile leaves about twelve dp around the clock.
            assertTrue(time, places.all { it.x > -12 && it.y > -12 && it.x + it.width < 73 && it.y + it.height < 73 })
        }
    }

}
