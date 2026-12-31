package com.scrcpy.remote.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchRemoteProtocolTest {
    private val id = "0123456789abcdef"

    private fun decode(text: String) = WatchRemoteProtocol.decodeRequest(text.toByteArray(Charsets.UTF_8))

    @Test fun everyCommandSurvivesTheTrip() {
        val commands = listOf(
            RemoteCommand.SearchYouTube("recette de crêpes"),
            RemoteCommand.OpenYouTubeSearch("recette de crêpes"),
            RemoteCommand.SearchWeb("météo à Lyon & \"demain\" ?"),
            RemoteCommand.SearchDeezer("Édith Piaf 🎵"),
            RemoteCommand.OpenShortcut("app_12ab"),
            RemoteCommand.ListShortcuts,
            RemoteCommand.ShortcutIcon("youtube"),
            RemoteCommand.GetMedia(),
            RemoteCommand.GetMedia("deezer"),
            RemoteCommand.Media(MediaAction.NEXT, "deezer"),
            RemoteCommand.MediaVolume(-3),
            RemoteCommand.MediaVolume(2, "youtube"),
            RemoteCommand.SeekTo(0),
            RemoteCommand.SeekTo(61_000, "deezer"),
            RemoteCommand.GetQueue("deezer"),
            RemoteCommand.PlayQueueItem(-1, "deezer"),
            RemoteCommand.PlayQueueItem(42),
            RemoteCommand.OpenResult(ResultKind.TRACK, "6297555"),
            RemoteCommand.OpenResult(ResultKind.VIDEO, "abc_DEF-123"),
            RemoteCommand.ArtistPage("310260"),
            RemoteCommand.GetLyrics(),
            RemoteCommand.GetLyrics("deezer"),
            RemoteCommand.SkipAd(),
            RemoteCommand.GetChapters("youtube"),
            RemoteCommand.SkipAd("youtube"),
            RemoteCommand.GetSuggestions(),
            RemoteCommand.GetSuggestions(VideoPage.RELATED),
            RemoteCommand.GetSuggestions(VideoPage.HISTORY),
            RemoteCommand.GetSuggestions(VideoPage.SUBSCRIPTIONS),
            RemoteCommand.GetSuggestions(VideoPage.WATCH_LATER),
            RemoteCommand.Wake("youtube"),
            RemoteCommand.GetSuggestions(more = true),
            RemoteCommand.GetScreen,
            RemoteCommand.GetLink,
            RemoteCommand.GetRelay,
            RemoteCommand.OpenWay(),
            RemoteCommand.OpenWay(hotspot = true),
            RemoteCommand.CloseWay,
            RemoteCommand.ListSettings,
            RemoteCommand.ChangeSetting(PhoneSetting.SKIP_ADS, on = false),
            RemoteCommand.ChangeSetting(PhoneSetting.RESUME_VIDEO, on = true),
            RemoteCommand.OnVideo(VideoAction.LIKE),
            RemoteCommand.OnVideo(VideoAction.WATCH_LATER),
            RemoteCommand.OnVideo(VideoAction.WATCH_LATER, "0123456789abcdef"),
            RemoteCommand.OpenDebugging,
            RemoteCommand.ListTickets,
            RemoteCommand.OpenClaude(ClaudePage.CHAT),
            RemoteCommand.OpenClaude(ClaudePage.CODE),
            RemoteCommand.OpenClaude(ClaudePage.CHAT, list = true),
            RemoteCommand.AskClaude(ClaudePage.CHAT, "Pourquoi le ciel est-il bleu ?"),
            RemoteCommand.AskClaude(ClaudePage.CODE, "\u00E9".repeat(WatchRemoteProtocol.MAX_PROMPT_LENGTH)),
            RemoteCommand.OpenResult(ResultKind.SUGGESTION, "0123456789abcdef"),
            RemoteCommand.ListChats,
            RemoteCommand.GetChat("0123456789abcdef"),
            RemoteCommand.ChatPicture("0123456789abcdef", "0123abcd"),
            RemoteCommand.ReplyToChat("0123456789abcdef", "J'arrive dans 5 min \uD83D\uDE09"),
            RemoteCommand.React("0123456789abcdef", "0123abcd", Reaction.HEART),
            RemoteCommand.React("0123456789abcdef", "0123abcd", Reaction.LIKE, later = true),
            RemoteCommand.ChatSeen("0123456789abcdef"),
            RemoteCommand.ChatSeen("0123456789abcdef", read = true),
            RemoteCommand.OpenChat("0123456789abcdef"),
            RemoteCommand.ReadPage,
            RemoteCommand.ClosePage,
            RemoteCommand.ReportPage,
            RemoteCommand.ScrollPage(down = true),
            RemoteCommand.ScrollPage(down = false),
            RemoteCommand.PressOnPage("0123abcd"),
            RemoteCommand.PagePicture("0123abcd"),
            RemoteCommand.WriteOnPage("Continue, mais plus simplement"),
            RemoteCommand.ListChatApps,
            RemoteCommand.FindChat("0123456789abcdef", "L\u00E9a Martin"),
            RemoteCommand.OpenFound("0123abcd"),
            RemoteCommand.SendToFound("J'arrive"),
        ) + MediaAction.entries.map { RemoteCommand.Media(it) } + DeezerMood.entries.map(RemoteCommand::OpenMood)
        for (command in commands) {
            val request = RemoteRequest(id, command)
            assertEquals(request, WatchRemoteProtocol.decodeRequest(WatchRemoteProtocol.encodeRequest(request)))
        }
    }

    @Test fun commandsOutsideTheListAreRefused() {
        assertNull(decode("1\n$id\nOPEN_URL\nhttps://example.com"))
        assertNull(decode("1\n$id\nsearch_web\ncrêpes"))
        assertNull(decode("1\n$id\n"))
        assertNull(decode("1\n$id"))
        assertNull(decode("2\n$id\nLIST_SHORTCUTS"))
        assertNull(decode("1\n$id\nREACT\n$id 0123abcd KISS"))
        assertNull(decode("1\n$id\nREACT\n$id 0123abcd"))
        assertNull(decode("1\n$id\nREPLY_TO_CHAT\n$id"))
        assertNull(decode("1\n$id\nREPLY_TO_CHAT\nlea Coucou"))
        assertNull(decode("1\n$id\nPRESS_ON_PAGE\nAutoriser"))
        assertNull(decode("1\n$id\nPAGE_PICTURE\n/sdcard/DCIM"))
        assertNull(decode("1\n$id\nSCROLL_PAGE\nLEFT"))
        assertNull(decode(""))
    }

    @Test fun badArgumentsAreRefused() {
        assertNull("no text", decode("1\n$id\nSEARCH_WEB"))
        assertNull("blank text", decode("1\n$id\nSEARCH_WEB\n   "))
        assertNull("two lines", decode("1\n$id\nSEARCH_WEB\none\ntwo"))
        assertNull("control character", decode("1\n$id\nSEARCH_WEB\na\u0007b"))
        assertNull("too long", decode("1\n$id\nSEARCH_WEB\n" + "a".repeat(WatchRemoteProtocol.MAX_QUERY_LENGTH + 1)))
        assertNotNull("longest", decode("1\n$id\nSEARCH_WEB\n" + "a".repeat(WatchRemoteProtocol.MAX_QUERY_LENGTH)))
        assertNull("package name", decode("1\n$id\nOPEN_SHORTCUT\ncom.example.app"))
        assertNull("path", decode("1\n$id\nOPEN_SHORTCUT\n../x"))
        assertNull("argument on a list", decode("1\n$id\nLIST_SHORTCUTS\nx"))
        assertNull("icon of a package", decode("1\n$id\nSHORTCUT_ICON\ncom.example.app"))
        assertNull("unknown action", decode("1\n$id\nMEDIA\nDELETE"))
        assertNull("two shortcuts", decode("1\n$id\nMEDIA\nNEXT deezer youtube"))
        assertNull("media of a package", decode("1\n$id\nGET_MEDIA\ncom.example.app"))
        assertNull("seek before the start", decode("1\n$id\nSEEK_TO\n-5"))
        assertNull("seek without a place", decode("1\n$id\nSEEK_TO"))
        assertNull("queue place", decode("1\n$id\nPLAY_QUEUE_ITEM\nx"))
        assertNull("ad of a package", decode("1\n$id\nSKIP_AD\ncom.example.app"))
        assertNull("argument on suggestions", decode("1\n$id\nGET_SUGGESTIONS\nx"))
        assertNull("argument on the screen", decode("1\n$id\nGET_SCREEN\nx"))
        assertNull("argument on the address", decode("1\n$id\nGET_LINK\nx"))
        assertNull("argument on the relay", decode("1\n$id\nGET_RELAY\nx"))
        assertNull("another way", decode("1\n$id\nOPEN_WAY\nx"))
        assertNull("argument on the end", decode("1\n$id\nCLOSE_WAY\nx"))
        for (video in listOf("", "DELETE", "LIKE $id", "WATCH_LATER abc_DEF-123", "WATCH_LATER $id $id")) {
            assertNull("video <$video>", decode("1\n$id\nON_VIDEO\n$video"))
        }
        for (ask in listOf("", "CHAT", "CHAT ", "CHAT  two", "CHAT a\tb", "URL x", "x", "CHAT " + "a".repeat(1001))) {
            assertNull("ask <$ask>", decode("1\n$id\nASK_CLAUDE\n$ask"))
        }
        for (find in listOf("", "com.whatsapp Tom", "0123456789abcdef", "0123456789abcdef ", "0123456789abcdef  Tom")) {
            assertNull("find <$find>", decode("1\n$id\nFIND_CHAT\n$find"))
        }
        assertNull("page of Claude", decode("1\n$id\nOPEN_CLAUDE\nSETTINGS"))
        assertNull("argument on debugging", decode("1\n$id\nOPEN_DEBUGGING\nx"))
        assertNull("unknown mood", decode("1\n$id\nOPEN_MOOD\nplaylist/5"))
        assertNull("artist address", decode("1\n$id\nARTIST_PAGE\n5/../6"))
        for (result in listOf("TRACK", "TRACK 0", "TRACK abc", "TRACK 5 6", "VIDEO 5", "VIDEO abc_DEF-12/", "SUGGESTION 5", "URL 5")) {
            assertNull(result, decode("1\n$id\nOPEN_RESULT\n$result"))
        }
        for (steps in listOf("0", "16", "-16", "+1", "1.5", "x", "")) {
            assertNull("volume $steps", decode("1\n$id\nMEDIA_VOLUME\n$steps"))
        }
    }

    @Test fun badEnvelopesAreRefused() {
        assertNull("request id", decode("1\nnot-an-id\nLIST_SHORTCUTS"))
        assertNull("broken UTF-8", WatchRemoteProtocol.decodeRequest(byteArrayOf(0x31, 0x0a, 0xC3.toByte(), 0x28)))
        assertNull("oversized", WatchRemoteProtocol.decodeRequest(ByteArray(5000) { 'a'.code.toByte() }))
    }

    @Test fun aRefusedCommandCanStillBeAnswered() {
        assertEquals(id, WatchRemoteProtocol.requestIdOf("1\n$id\nOPEN_URL\nx".toByteArray()))
        assertNull(WatchRemoteProtocol.requestIdOf("1\nnope\nOPEN_URL\nx".toByteArray()))
    }

    @Test fun dictatedTextIsMadeIntoOneLine() {
        assertEquals("recette de crêpes", WatchRemoteProtocol.cleanQuery("  recette\nde \t crêpes\u0000 "))
        assertNull(WatchRemoteProtocol.cleanQuery(" \n\t "))
        assertEquals("ab", WatchRemoteProtocol.cleanQuery("a\uD83Cb"))
    }

    @Test fun aLongTextIsNotCutThroughAnEmoji() {
        val cut = WatchRemoteProtocol.cleanQuery("a".repeat(WatchRemoteProtocol.MAX_QUERY_LENGTH - 1) + "🎵")!!
        assertEquals("a".repeat(WatchRemoteProtocol.MAX_QUERY_LENGTH - 1), cut)
        assertEquals(cut, WatchRemoteProtocol.cleanQuery(cut))
    }

    @Test fun repliesSurviveTheTrip() {
        val withRow = setOf(RemoteStatus.ICON, RemoteStatus.MEDIA, RemoteStatus.SCREEN, RemoteStatus.LINK,
            RemoteStatus.RELAY, RemoteStatus.WAY, RemoteStatus.CHAT, RemoteStatus.LAST_VIDEO)
        for (status in RemoteStatus.entries - withRow) {
            val reply = RemoteReply(id, status)
            assertEquals(reply, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(reply)))
        }
        val list = RemoteReply(id, RemoteStatus.SHORTCUTS, StoredShortcuts.defaults.map { it.toRemote() })
        assertEquals(list, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(list)))
    }

    @Test fun iconsAndPlaybackSurviveTheTrip() {
        val icon = RemoteReply(id, RemoteStatus.ICON, icon = "iVBORw0KGgo=")
        assertEquals(icon, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(icon)))
        val largest = RemoteReply(id, RemoteStatus.ICON, icon = "A".repeat(WatchRemoteProtocol.MAX_ICON_LENGTH))
        assertEquals(largest, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(largest)))

        val playing = MediaState("Deezer", "Alors on danse", "Stromae", true, 61_000, 206_000, 7, 25,
            setOf(MediaAction.PLAY_PAUSE, MediaAction.NEXT), "deezer", seekable = true, hasQueue = true)
        val live = MediaState("YouTube", "", "", false, 0, 0, 0, 0, emptySet())
        val ad = live.copy(ad = AdState.SKIPPABLE)
        for (media in listOf(playing, live, ad)) {
            for (status in listOf(RemoteStatus.MEDIA, RemoteStatus.LAST_VIDEO)) {
                val reply = RemoteReply(id, status, media = media)
                assertEquals(reply, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(reply)))
            }
        }
    }

    @Test fun aFullListOfResultsSurvivesTheTrip() {
        val results = (1..WatchRemoteProtocol.MAX_RESULTS).map {
            RemoteResult(ResultKind.TRACK, "$it", "é".repeat(80), "🎵".repeat(40),
                "A".repeat(WatchRemoteProtocol.MAX_PICTURE_LENGTH))
        }
        for (list in listOf(results, listOf(RemoteResult(ResultKind.VIDEO, "abc_DEF-123", "Titre")))) {
            val reply = RemoteReply(id, RemoteStatus.RESULTS, results = list)
            assertEquals(reply, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(reply)))
        }
    }

    @Test fun aFullListOfSuggestionsSurvivesTheTrip() {
        val reply = RemoteReply(id, RemoteStatus.RESULTS, results = (1..WatchRemoteProtocol.MAX_SUGGESTIONS).map {
            RemoteResult(ResultKind.SUGGESTION, "0123456789abcde$it", "\uD83C\uDFB5".repeat(40), "\uD83C\uDFB5".repeat(40),
                "A".repeat(WatchRemoteProtocol.MAX_SUGGESTION_PICTURE_LENGTH))
        })
        assertEquals(reply, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(reply)))
    }

    @Test fun aFullListOfChaptersSurvivesTheTrip() {
        val reply = RemoteReply(id, RemoteStatus.CHAPTERS, chapters = (1L..WatchRemoteProtocol.MAX_CHAPTERS).map {
            LyricLine(it * 10_000, "\uD83C\uDFB5".repeat(60))
        })
        assertEquals(reply, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(reply)))
    }

    @Test fun theSizeOfTheScreenSurvivesTheTrip() {
        val reply = RemoteReply(id, RemoteStatus.SCREEN, screen = PhoneScreen(1080, 2400))
        assertEquals(reply, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(reply)))
    }

    @Test fun theAddressOfThePhoneSurvivesTheTrip() {
        for (link in listOf(PhoneLink("192.168.1.20", 37_123, true), PhoneLink("10.0.0.255", null))) {
            val reply = RemoteReply(id, RemoteStatus.LINK, link = link)
            assertEquals(reply, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(reply)))
        }
        for (row in listOf("", "\t5555\t0", "example.com\t5555\t0", "1.2.3\t5555\t0", "1.2.3.4.\t5555\t0",
            "1.2.3.4.5\t5555\t0", "1.2.3.256\t5555\t0", "1.2.3.4\t65536\t0", "1.2.3.4\t-1\t0", "1.2.3.4\t5555", "1.2.3.4\t5555\t2")) {
            assertNull(row, WatchRemoteProtocol.decodeReply("1\n$id\nLINK\n$row".toByteArray()))
        }
    }

    @Test fun theRelaySurvivesTheTrip() {
        val secret = "0123456789abcdef0123456789abcdef"
        for (relay in listOf(PhoneRelay(true, secret), PhoneRelay(false, secret))) {
            val reply = RemoteReply(id, RemoteStatus.RELAY, relay = relay)
            assertEquals(reply, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(reply)))
        }
        for (row in listOf("", "1", "1\t", "2\t$secret", "1\t$secret; reboot", "1\t$id")) {
            assertNull(row, WatchRemoteProtocol.decodeReply("1\n$id\nRELAY\n$row".toByteArray()))
        }
    }

    @Test fun theWayOverWifiSurvivesTheTrip() {
        val key = "0123456789abcdef".repeat(4)
        val print = "fedcba9876543210".repeat(4)
        for (way in listOf(
            PhoneWay(listOf("192.168.43.1", "10.0.0.7"), 40_123, key, print, hotspot = true),
            PhoneWay(listOf("192.168.1.20"), 1, key, print),
        )) {
            val reply = RemoteReply(id, RemoteStatus.WAY, way = way)
            assertEquals(reply, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(reply)))
        }
        val four = List(4) { "10.0.0.$it" }.joinToString(",")
        for (row in listOf("", "\t1\t$key\t$print\t0", "example.com\t1\t$key\t$print\t0", "10.0.0.1,\t1\t$key\t$print\t0",
            "10.0.0.1\t0\t$key\t$print\t0", "10.0.0.1\t65536\t$key\t$print\t0", "10.0.0.1\t1\t$id\t$print\t0",
            "10.0.0.1\t1\t$key\t\t0", "10.0.0.1\t1\t$key\t$print", "$four\t1\t$key\t$print\t0")) {
            assertNull(row, WatchRemoteProtocol.decodeReply("1\n$id\nWAY\n$row".toByteArray()))
        }
    }

    @Test fun theSettingsSurviveTheTrip() {
        for (settings in listOf(PhoneSetting.entries.associateWith { it == PhoneSetting.SKIP_ADS }, emptyMap())) {
            val reply = RemoteReply(id, RemoteStatus.SETTINGS, settings = settings)
            assertEquals(reply, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(reply)))
        }
        for (row in listOf("", "SKIP_ADS", "SKIP_ADS\tyes", "OTHER\t1", "SKIP_ADS\t1\t1", "SKIP_ADS\t1\nSKIP_ADS\t0")) {
            assertNull(row, WatchRemoteProtocol.decodeReply("1\n$id\nSETTINGS\n$row".toByteArray()))
        }
        for (argument in listOf("", "\nSKIP_ADS", "\nSKIP_ADS 2", "\nOTHER 1", "\nSKIP_ADS 1 1")) {
            assertNull(argument, WatchRemoteProtocol.decodeRequest("1\n$id\nCHANGE_SETTING$argument".toByteArray()))
        }
    }

    @Test fun aFullQueueSurvivesTheTrip() {
        val queue = (1L..WatchRemoteProtocol.MAX_QUEUE_ITEMS).map { QueueItem(it, "é".repeat(80), "🎵".repeat(40), it == 1L) }
        for (list in listOf(queue, listOf(QueueItem(-1, "Titre", "", false)))) {
            val reply = RemoteReply(id, RemoteStatus.QUEUE, queue = list)
            assertEquals(reply, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(reply)))
        }
    }

    @Test fun aTitleCannotAddFieldsToTheMessage() {
        val media = MediaState("App", "a\tb\nc", "x".repeat(300), true, -5, 10, 1, 2, emptySet())
        val reply = WatchRemoteProtocol.decodeReply(
            WatchRemoteProtocol.encodeReply(RemoteReply(id, RemoteStatus.MEDIA, media = media)),
        )!!
        assertEquals("a b c", reply.media!!.title)
        assertEquals(WatchRemoteProtocol.MAX_MEDIA_TEXT_LENGTH, reply.media!!.artist.length)
        assertEquals(0L, reply.media!!.positionMs)
    }

    @Test fun badRepliesAreRefused() {
        fun reply(text: String) = WatchRemoteProtocol.decodeReply(text.toByteArray())
        assertNull(reply("1\n$id\nFINISHED"))
        assertNull(reply("1\n$id\nICON"))
        assertNull(reply("1\n$id\nICON\nnot base64!"))
        assertNull(reply("1\n$id\nMEDIA"))
        assertNull(reply("1\n$id\nMEDIA\nApp\tTitle\tArtist\t1\t0\t0\t0\t0"))
        assertNull(reply("1\n$id\nMEDIA\nApp\tTitle\tArtist\t1\t-1\t0\t0\t0\t\t\t0\t0\tNONE"))
        assertNull(reply("1\n$id\nMEDIA\nApp\tTitle\tArtist\t1\t0\t0\t0\t0\t\tcom.app\t0\t0\tNONE"))
        assertNull(reply("1\n$id\nMEDIA\nApp\tTitle\tArtist\t1\t0\t0\t0\t0\t\tdeezer\tyes\t0\tNONE"))
        assertNull(reply("1\n$id\nQUEUE\n5\t1\t\t"))
        assertNull(reply("1\n$id\nQUEUE\nx\t1\tTitle\t"))
        assertNull(reply("1\n$id\nMEDIA\nApp\tTitle\tArtist\t1\t0\t0\t0\t0\tDELETE\t\t0\t0\tNONE"))
        assertNull(reply("1\n$id\nMEDIA\nApp\tTitle\tArtist\t1\t0\t0\t0\t0\t\t\t0\t0\tMAYBE"))
        assertNull(reply("1\n$id\nSCREEN"))
        assertNull(reply("1\n$id\nSCREEN\n1080"))
        assertNull(reply("1\n$id\nSCREEN\n1080\t-5"))
        assertNull(reply("1\n$id\nRESULTS\nTRACK\t5\t\t\t"))
        assertNull(reply("1\n$id\nRESULTS\nTRACK\t5\tTitle\t\tnot base64!"))
        assertNull(reply("1\n$id\nRESULTS\nTRACK\tx\tTitle\t\t"))
        assertNull(reply("1\n$id\nLYRICS\n-5\tline"))
        assertNull(reply("1\n$id\nLYRICS\nline"))
        assertNull(reply("1\n$id\nOPENED\nweb\tWEB\tWeb"))
        assertNull(reply("1\n$id\nSHORTCUTS\nweb\tOTHER\tWeb"))
        assertNull(reply("1\n$id\nSHORTCUTS\nweb\tWEB"))
        assertNull(reply("1\n$id\nSHORTCUTS\n" + (0..WatchRemoteProtocol.MAX_SHORTCUTS).joinToString("\n") { "a$it\tAPP\tApp" }))
    }

    @Test fun packageNamesStayOnThePhone() {
        val bytes = WatchRemoteProtocol.encodeReply(
            RemoteReply(id, RemoteStatus.SHORTCUTS, StoredShortcuts.defaults.map { it.toRemote() }),
        )
        val text = bytes.toString(Charsets.UTF_8)
        assertTrue(StoredShortcuts.defaults.mapNotNull { it.packageName }.none { it in text })
    }

    @Test fun searchTextCannotChangeTheAddress() {
        assertEquals(
            "https://www.youtube.com/results?search_query=recette%20de%20cr%C3%AApes",
            WatchSearchUrls.youTube("recette de crêpes"),
        )
        assertEquals("https://www.google.com/search?q=a%26b%3Dc%23d%2B1", WatchSearchUrls.web("a&b=c#d+1"))
        assertEquals("https://claude.ai/code/new?q=a%26b%20%23c", WatchSearchUrls.claudeCode("a&b #c"))
        assertEquals(
            "https://api.deezer.com/search/artist?limit=3&q=a%26limit%3D9%23",
            WatchSearchUrls.deezerCatalogue(ResultKind.ARTIST, "a&limit=9#", 3),
        )
        assertEquals(
            "https://lrclib.net/api/get?track_name=a%26b&artist_name=c%20d&duration=204&album_name=e%23",
            WatchSearchUrls.lyrics("a&b", "c d", "e#", 204),
        )
    }
}
