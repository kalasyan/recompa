package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.sources.PcSourceRules
import io.github.kalasyan.recompa.core.catalog.Game
import io.github.kalasyan.recompa.core.catalog.DeliveryMode
import io.github.kalasyan.recompa.core.catalog.Delivery
import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.PcFiles
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.catalog.Requirements
import io.github.kalasyan.recompa.core.download.SharedChunks
import io.github.kalasyan.recompa.core.epic.EpicChunk
import io.github.kalasyan.recompa.core.epic.EpicContent
import io.github.kalasyan.recompa.core.epic.EpicFile
import io.github.kalasyan.recompa.core.epic.EpicFormatException
import io.github.kalasyan.recompa.core.epic.EpicGame
import io.github.kalasyan.recompa.core.epic.EpicIds
import io.github.kalasyan.recompa.core.epic.EpicManifest
import io.github.kalasyan.recompa.core.epic.EpicMatch
import io.github.kalasyan.recompa.core.epic.EpicOwned
import io.github.kalasyan.recompa.core.epic.EpicPart
import io.github.kalasyan.recompa.core.epic.EpicSignIn
import io.github.kalasyan.recompa.core.sources.GameUpdates
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.DeflaterOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EpicContentTest {
    /** Little-endian numbers and Unreal's strings, as Epic writes them. */
    private class Out {
        val bytes = ByteArrayOutputStream()
        fun byte(n: Int) = apply { bytes.write(n) }
        fun int(n: Int) = raw(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(n).array())
        fun long(n: Long) = raw(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(n).array())
        fun raw(b: ByteArray) = apply { bytes.write(b) }
        fun guid(g: String) = apply { g.chunked(8).forEach { int(it.toLong(16).toInt()) } }
        fun string(s: String) = when {
            s.isEmpty() -> int(0)
            s.all { it.code < 128 } -> int(s.length + 1).raw(s.toByteArray()).byte(0)
            else -> int(-(s.length + 1)).raw(s.toByteArray(Charsets.UTF_16LE)).byte(0).byte(0)
        }
        /** A section: its size (counting itself), then what [write] writes, and [extra] bytes a newer version could add. */
        fun section(extra: Int = 0, write: Out.() -> Unit) = apply {
            val body = Out().apply(write).raw(ByteArray(extra)).done()
            int(body.size + 4).raw(body)
        }
        fun done(): ByteArray = bytes.toByteArray()
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b)
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun zip(b: ByteArray) = ByteArrayOutputStream().also { o -> DeflaterOutputStream(o).use { it.write(b) } }.toByteArray()
    private fun seal(b: ByteArray, iv: ByteArray): Pair<ByteArray, ByteArray> {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(ByteArray(32) { 7 }, "AES"), GCMParameterSpec(128, iv))
        val out = c.doFinal(b)
        return out.copyOf(out.size - 16) to out.copyOfRange(out.size - 16, out.size)
    }

    private val guid = "0000000A0000000B0000000CFFFFFFFD"
    private val secret = "11111111222222223333333344444444"
    private val secrets = mapOf(secret to "07".repeat(32))
    private val data = ByteArray(1000) { (it * 31).toByte() }

    private fun manifest(version: Int, hidden: Boolean = false, extra: Int = 0): ByteArray {
        val names = listOf("Data\\main.pak", "Datos/ñandú.txt")
        val body = Out()
            .section(extra) {
                byte(0).int(version).byte(0).int(0).string("Fox").string("1.2").string("fox.exe").string("").int(0).string("").string("").string("")
            }
            .section(extra) {
                byte(0).int(1).guid(guid).long(-2L).raw(sha(data)).byte(7).int(data.size).long(500)
                if (version >= 22) guid(if (hidden) secret else "0".repeat(32)).int(400).raw(ByteArray(16))
            }
            .section(extra) {
                byte(0).int(2)
                names.forEach { string(if (hidden) "" else it) }
                repeat(2) { string("") }
                raw(sha(data.copyOf(900))).raw(sha(data.copyOfRange(900, 1000)))
                byte(0).byte(0)
                int(0).int(1).string("de-DE")
                int(2).int(28).guid(guid).int(0).int(600).int(28).guid(guid).int(600).int(300)
                int(1).int(28).guid(guid).int(900).int(100)
            }
            .section { byte(0).int(0) }
        var tag = ByteArray(16)
        if (hidden) {
            val plain = Out().string("fox.exe").string("").int(0).repeatEmpty(5).apply { names.forEach { string(it).string("") } }.done()
            val iv = ByteArray(12) { it.toByte() }
            val (sealed, t) = seal(zip(plain), iv)
            tag = t
            val block = Out().section { int(0).byte(1).int(plain.size).int(sealed.size).int(iv.size).raw(iv) }.int(sealed.size).raw(sealed).done()
            body.section { byte(0).int(block.size).raw(block) }
        }
        val raw = body.done()
        val packed = zip(raw)
        val head = Out().int(0x44BEC00C).int(if (version >= 22) 73 else 41).int(raw.size).int(packed.size).raw(sha(raw)).byte(if (hidden) 3 else 1).int(version)
        if (version >= 22) head.guid(if (hidden) secret else "0".repeat(32)).raw(tag)
        return head.raw(packed).done()
    }

    private fun Out.repeatEmpty(n: Int) = apply { repeat(n) { string("") } }

    private fun check(m: EpicManifest) {
        assertEquals("1.2", m.buildVersion)
        assertEquals(listOf("Data/main.pak", "Datos/ñandú.txt"), m.files.map { it.path })
        assertEquals(listOf(900L, 100L), m.files.map { it.size })
        assertEquals(listOf(EpicPart(guid, 0, 600), EpicPart(guid, 600, 300)), m.files[0].parts)
        assertEquals(hex(sha(data.copyOf(900))), m.files[0].sha1)
        assertEquals(listOf("de-DE"), m.files[1].tags)
    }

    @Test
    fun readsBinaryManifests() {
        val m = EpicManifest.parse(manifest(18))
        check(m)
        assertEquals("ChunksV4/07/FFFFFFFFFFFFFFFE_$guid.chunk", m.chunkPath(m.chunks.getValue(guid)))
        // What a later version adds at the end of a section is skipped.
        check(EpicManifest.parse(manifest(21, extra = 9)))
    }

    @Test
    fun readsNewerManifestsAndHiddenNames() {
        val plain = EpicManifest.parse(manifest(22))
        check(plain)
        assertEquals("ChunksV5/plain/07/_v________8_CgAAAAsAAAAMAAAA_f___w.chunk", plain.chunkPath(plain.chunks.getValue(guid)))
        val hidden = EpicManifest.parse(manifest(24, hidden = true), secrets)
        check(hidden)
        assertEquals("ChunksV5/EREREiIiIjMzMzRERERA/".take(9), hidden.chunkPath(hidden.chunks.getValue(guid)).take(9))
        assertFailsWith<EpicFormatException> { EpicManifest.parse(manifest(24, hidden = true)) }
    }

    @Test
    fun readsJsonManifests() {
        fun blob(n: Long, bytes: Int) = (0 until bytes).joinToString("") { "%03d".format((n shr (8 * it)) and 0xff) }
        val fileSha = sha(data.copyOf(900)).joinToString("") { "%03d".format(it.toInt() and 0xff) }
        val m = EpicManifest.parse("""{"ManifestFileVersion":"${blob(13, 4)}","bIsFileData":false,"BuildVersionString":"9",
            "FileManifestList":[{"Filename":"a/b.bin","FileHash":"$fileSha","FileChunkParts":[{"Guid":"$guid","Offset":"${blob(0, 4)}","Size":"${blob(900, 4)}"}]}],
            "ChunkHashList":{"$guid":"${blob(-2, 8)}"},"ChunkShaList":{"$guid":"${hex(sha(data)).uppercase()}"},
            "DataGroupList":{"$guid":"007"},"ChunkFilesizeList":{"$guid":"${blob(500, 8)}"}}""".toByteArray())
        assertEquals("9", m.buildVersion)
        assertEquals(EpicFile("a/b.bin", hex(sha(data.copyOf(900))), listOf(EpicPart(guid, 0, 900))), m.files.single())
        assertEquals("ChunksV3/07/FFFFFFFFFFFFFFFE_$guid.chunk", m.chunkPath(m.chunks.getValue(guid)))
        assertEquals(hex(sha(data)), m.chunks.getValue(guid).sha1)
    }

    @Test
    fun refusesDamagedManifests() {
        val good = manifest(18)
        for (n in listOf(0, 3, 30, 60, good.size - 5)) assertFailsWith<EpicFormatException> { EpicManifest.parse(good.copyOf(n)) }
        assertFailsWith<EpicFormatException> { EpicManifest.parse("<html>".toByteArray()) }
    }

    private fun chunk(version: Int, storedAs: Int): ByteArray {
        var stored = if (storedAs and 1 != 0) zip(data) else data
        var tag = ByteArray(16)
        if (storedAs and 2 != 0) seal(stored, sha(data).copyOf(12)).let { stored = it.first; tag = it.second }
        val head = Out().int(0xB1FE3AA2.toInt()).int(version).int(if (version >= 4) 98 else 66).int(stored.size).guid(guid).long(1).byte(storedAs)
            .raw(sha(data)).byte(3).int(data.size)
        if (version >= 4) head.guid(secret).raw(tag)
        return head.raw(stored).done()
    }

    @Test
    fun opensAndChecksChunks() {
        val info = EpicChunk(guid, 1, hex(sha(data)), 7, data.size)
        assertContentEquals(data, EpicManifest.openChunk(chunk(3, 0), info))
        assertContentEquals(data, EpicManifest.openChunk(chunk(3, 1), info))
        assertContentEquals(data, EpicManifest.openChunk(chunk(4, 3), info, secrets))
        assertFailsWith<EpicFormatException> { EpicManifest.openChunk(chunk(4, 3), info) }
        assertFailsWith<EpicFormatException> { EpicManifest.openChunk(chunk(3, 0).also { it[500] = 0; it[501] = 0 }, info) }
        assertFailsWith<EpicFormatException> { EpicManifest.openChunk(chunk(3, 1).copyOf(200), info) }
        assertFailsWith<EpicFormatException> { EpicManifest.openChunk("<html>".toByteArray(), info) }
    }

    @Test
    fun readsTheSignInPage() {
        assertEquals(EpicSignIn.Code("abc"), EpicContent.signIn("""{"redirectUrl":"https://localhost/?code=abc","authorizationCode":"abc","sid":null}"""))
        val error = "\"errorCode\":\"errors.com.epicgames.oauth.corrective_action_required\""
        val eula = assertIs<EpicSignIn.ActionNeeded>(EpicContent.signIn("""{$error,"metadata":{"correctiveAction":"EULA_ACCEPTANCE","continuation":"c1"}}"""))
        assertEquals("acceptEula", eula.acceptPath)
        assertEquals("c1", eula.continuation)
        val privacy = assertIs<EpicSignIn.ActionNeeded>(EpicContent.signIn("""{$error,"correctiveAction":"PRIVACY_POLICY_ACCEPTANCE","continuation":"c2"}"""))
        assertEquals("acceptPrivacyPolicy", privacy.acceptPath)
        // Something only Epic's website can do.
        assertNull(EpicSignIn.ActionNeeded("DATE_OF_BIRTH", "c").acceptPath)
        assertNull(EpicSignIn.ActionNeeded("EULA_ACCEPTANCE", "").acceptPath)
        assertNull(EpicContent.signIn("""{"redirectUrl":"x","authorizationCode":null}"""))
        assertNull(EpicContent.signIn("Loading..."))
    }

    @Test
    fun readsTheLibrary() {
        val games = EpicContent.assets("""[{"appName":"Fox","labelName":"Live","buildVersion":"1.2","catalogItemId":"i1","namespace":"n1"},
            {"appName":"UE_5","buildVersion":"5","catalogItemId":"i2","namespace":"ue"}]""")
        assertEquals(listOf(EpicGame("Fox", "n1", "i1", "1.2")), games)
        assertEquals("Fox Tale", EpicContent.withDetails(games[0], """{"i1":{"title":"Fox Tale"}}""").title)
        assertTrue(EpicContent.withDetails(games[0], """{"i1":{"title":"Fox Tale: Hats","mainGameItem":{"id":"x"}}}""").let { it.dlc && it.mainItem == "x" })
        // As kept by the version before DLC were downloaded.
        assertEquals("", EpicContent.decodeLibrary("""[{"appName":"a","namespace":"n","itemId":"i","build":"1","dlc":true}]""").single().mainItem)
        assertEquals(games[0], EpicContent.withDetails(games[0], "{}"))
        assertEquals(games, EpicContent.decodeLibrary(EpicContent.encodeLibrary(games)))
        assertEquals(emptyList(), EpicContent.decodeLibrary("broken"))
    }

    private fun port(game: String, epic: String? = null, platform: String = "pc") = Port(id = "p", name = game, game = game, originalPlatform = platform,
        type = "source-port", forks = emptyList(), requirements = Requirements(listOf("arm64-v8a"), 24), assets = emptyList(), epic = epic)

    private fun EpicContent.match(port: Port, games: List<EpicGame>, chose: String? = null, asset: Asset? = null) = match(port, EpicOwned(games), null, chose, asset)
    private fun EpicContent.matches(port: Port, games: List<EpicGame>, choices: Map<String, String> = emptyMap()) = matches(port, EpicOwned(games), choices)
    private fun EpicContent.search(port: Port, games: List<EpicGame>, query: String) = search(port, EpicOwned(games), query)

    @Test
    fun aBigLibraryAgainstTheWholeCatalogIsQuick() {
        val games = (1..2000).map { EpicGame("app$it", "n", "i$it", "1", "The Game™ of Número $it: Édition") }
        val ports = (1..2000).map { port("Game of Numero $it Edition").copy(id = "p$it") }
        val start = System.nanoTime()
        val owned = EpicOwned(games)
        assertEquals(2000, ports.sumOf { EpicContent.matches(it, owned).size })
        val ms = (System.nanoTime() - start) / 1_000_000
        println("matching took $ms ms")
        // Tens of ms; making every name comparable again for every port takes many seconds.
        assertTrue(ms < 2000, "$ms ms")
    }

    @Test
    fun matchesByCatalogThenByTitle() {
        val hats = EpicGame("Hats", "n", "i0", "1", "Fox Tale", dlc = true)
        val fox = EpicGame("Fox", "n", "i1", "1", "Fox Tale™")
        val games = listOf(hats, fox)
        assertEquals(fox, EpicContent.match(port("Other", epic = "fox"), games)?.takeIf { it.sure }?.game)
        assertEquals(fox, EpicContent.match(port("Other", epic = "Fox Tale"), games)?.takeIf { it.sure }?.game)
        val byTitle = EpicContent.match(port("FOX TALE"), games)
        assertEquals(fox, byTitle?.game)
        assertFalse(byTitle!!.sure)
        // The catalog names another game: a title that looks the same is not it.
        assertNull(EpicContent.match(port("Fox Tale", epic = "FoxRemake"), games))
        assertNull(EpicContent.match(port("Fox Tale", platform = "n64"), games))
        assertNull(EpicContent.match(port("Fox Tale 2"), games))
        // A title not known yet matches nothing.
        assertNull(EpicContent.match(port("™"), listOf(fox.copy(title = ""))))
    }

    @Test
    fun readsWhereABuildIs() {
        val b = EpicContent.build("""{"elements":[{"buildVersion":"1.2","hash":"ABCD","secrets":{"aa":"01"},"manifests":[
            {"uri":"https://a.example/Builds/x/m.manifest","queryParams":[{"name":"t","value":"1%2F"},{"name":"u","value":"2"}]},
            {"uri":"https://b.example/Builds/x/m.manifest"}]}]}""")!!
        assertEquals(listOf("https://a.example/Builds/x/m.manifest?t=1%2F&u=2", "https://b.example/Builds/x/m.manifest"), b.manifestUrls)
        assertEquals(listOf("https://a.example/Builds/x", "https://b.example/Builds/x"), b.baseUrls)
        assertEquals("abcd", b.hash)
        assertEquals(mapOf("AA" to "01"), b.secrets)
        assertNull(EpicContent.build("""{"elements":[]}"""))
    }

    private fun file(path: String, vararg tags: String) = EpicFile(path, "aa", listOf(EpicPart(guid, 0, 10)), tags.toList())

    @Test
    fun choosesFilesForTheLanguage() {
        val files = listOf(file("base"), file("en", "English"), file("de", "de-DE"), file("hd", "HighRes"), file("both", "French", "German"))
        assertEquals(listOf("base", "de", "hd", "both"), EpicContent.chooseFiles(files, "de-AT").map { it.path })
        // No Spanish: English.
        assertEquals(listOf("base", "en", "hd"), EpicContent.chooseFiles(files, "es-ES").map { it.path })
    }

    @Test
    fun plansWhatThePortTakes() {
        val game = EpicGame("Fox", "n", "i", "1", "Fox Tale")
        val files = listOf(file("Fox/Data/a:b.pak"), file("Fox/fox.exe"), file("../evil"))
        fun plan(pc: PcFiles?) = EpicContent.plan("p/a", "Fox", listOf(EpicContent.Part(game, "h", files)), pc)
        val all = assertIs<EpicContent.Planned.Ok>(plan(null)).plan
        assertEquals(listOf("Fox/Data/a:b.pak", "Fox/fox.exe"), all.files.map { it.path })
        assertEquals("epic", all.source)
        assertEquals(EpicContent.Ref("Fox", "n", "i", "h", "Fox/Data/a:b.pak"), EpicContent.parseRef(all.files[0].ref))
        val some = assertIs<EpicContent.Planned.Ok>(plan(PcFiles(include = listOf("Data/**"), rootMarker = "fox.exe"))).plan
        assertEquals(listOf("Data/a:b.pak"), some.files.map { it.path })
        // Another game with the same name: it isn't downloaded.
        assertEquals(listOf("Base"), assertIs<EpicContent.Planned.WrongGame>(plan(PcFiles(required = listOf("Base")))).missing)
    }

    @Test
    fun plansTheDlcWithTheGame() {
        val game = EpicGame("Fox", "n", "i", "1", "Fox Tale")
        val hats = EpicGame("Hats", "n", "i2", "1", "Fox Tale: Hats", dlc = true, mainItem = "i")
        val other = EpicGame("Other", "n", "i3", "1", "Other DLC", dlc = true, mainItem = "x")
        assertEquals(listOf(hats), EpicContent.dlcOf(game, listOf(game, hats, other)))
        val plan = assertIs<EpicContent.Planned.Ok>(EpicContent.plan("p/a", "Fox", listOf(
            EpicContent.Part(game, "h1", listOf(file("fox.exe"), file("Data/list.txt"))),
            EpicContent.Part(hats, "h2", listOf(file("data/list.txt"), file("Data/hats.pak"))),
        ), PcFiles(required = listOf("fox.exe", "Data/hats.pak")))).plan
        assertEquals(listOf("fox.exe" to "Fox", "data/list.txt" to "Hats", "Data/hats.pak" to "Hats"),
            plan.files.map { it.path to EpicContent.parseRef(it.ref)!!.appName })
    }

    @Test
    fun thePlayersChoiceWins() {
        val fox = EpicGame("Fox", "n", "i1", "1", "Fox Tale")
        val gold = EpicGame("Gold", "n", "i2", "1", "Fox Tale: A Very Long Subtitle")
        val games = listOf(fox, gold)
        assertEquals(EpicMatch(gold, sure = true), EpicContent.match(port("Fox Tale", epic = "Fox"), games, chose = "Gold"))
        assertNull(EpicContent.match(port("Fox Tale"), games, chose = ""))
        // No longer in the account: as if nothing was chosen.
        assertEquals(EpicMatch(fox, sure = false), EpicContent.match(port("Fox Tale"), games, chose = "Gone"))
    }

    @Test
    fun knownIdsWithoutTheCatalog() {
        val id = EpicIds.GAMES.getValue("fallout2-ce")
        val game = EpicGame(id, "n", "i", "1", "Fallout 2: A Post Nuclear Role Playing Game")
        assertEquals(EpicMatch(game, sure = true), EpicContent.match(port("Fallout 2").copy(id = "fallout2-ce"), listOf(game)))
        assertNull(EpicContent.match(port("Fallout 2", epic = "Another").copy(id = "fallout2-ce"), listOf(game)))
        assertNull(EpicContent.match(port("Barony").copy(id = "barony"), listOf(game.copy(title = "Barony"))))
    }

    @Test
    fun untestedGamesAreOfferedAndSaid() {
        val rise = EpicGame(EpicIds.UNTESTED.getValue("rottr-android"), "n", "i", "1", "Rise of the Tomb Raider: 20 Year Celebration")
        val rottr = port("Rise of the Tomb Raider").copy(id = "rottr-android")
        assertEquals(EpicMatch(rise, sure = true, untested = true), EpicContent.match(rottr, listOf(rise)))
        assertEquals(EpicMatch(rise, sure = true, untested = true), EpicContent.match(rottr, listOf(rise), chose = rise.appName))
        // Another edition, by its title.
        val plain = rise.copy(appName = "x", title = "Rise of the Tomb Raider")
        assertEquals(EpicMatch(plain, sure = false), EpicContent.match(rottr, listOf(plain)))
        assertTrue(EpicIds.GAMES.keys.none { it in EpicIds.UNTESTED || it in EpicIds.NOT_EPIC })
        assertTrue(EpicIds.UNTESTED.keys.none { it in EpicIds.NOT_EPIC })
    }

    @Test
    fun eachGameOfACollectionHasItsOwn() {
        val asset = Asset("game", "Folder", manual = true, delivery = Delivery(DeliveryMode.IN_APP_PICKER))
        val both = port("Fallout 3 & New Vegas").copy(id = "fallout-android", toolKind = Port.COLLECTION_KIND,
            games = listOf(Game("fnv", "NV", assets = listOf(asset)), Game("fo3", "3", assets = listOf(asset))))
        val (nv, three) = both.games.map { it.collectionAssets.single() }
        val fo3 = EpicGame(EpicIds.UNTESTED.getValue("fallout-android/fo3-game"), "n", "i", "1", "Fallout 3: Game of the Year Edition")
        assertEquals(EpicMatch(fo3, sure = true, untested = true), EpicContent.match(both, listOf(fo3), asset = three))
        assertNull(EpicContent.match(both, listOf(fo3), asset = nv))
        assertEquals(listOf(fo3), EpicContent.matches(both, listOf(fo3)).map { it.game })
        assertEquals(emptyList(), EpicContent.matches(both, listOf(fo3), mapOf("fallout-android/fo3-game" to "")))
        assertTrue(PcSourceRules.canTakeFromInstall(both, three))
        // Cave Story+: a Switch port in the catalog that takes the PC files too.
        val cave = port("Cave Story+", platform = "switch").copy(id = "doukutsu-rs")
        assertTrue(PcSourceRules.canTakeFromInstall(cave, asset))
        assertEquals(false, PcSourceRules.canTakeFromInstall(cave.copy(id = "other"), asset))
    }

    @Test
    fun searchesTheLibraryLikeliestFirst() {
        val games = listOf("Alan Wake", "Fallout Tactics", "Fallout 2: A Post Nuclear Role Playing Game", "Zuma").mapIndexed { i, t -> EpicGame("$i", "n", "$i", "1", t) } +
            EpicGame("d", "n", "d", "1", "Fallout DLC", dlc = true)
        assertEquals(listOf("2", "1", "0", "3"), EpicContent.search(port("Fallout 2"), games, "").map { it.appName })
        assertEquals(listOf("2"), EpicContent.search(port("x"), games, "nucl fall").map { it.appName })
        assertEquals(emptyList(), EpicContent.search(port("x"), games, "nothing"))
    }

    @Test
    fun foldersAndUpdates() {
        assertEquals("Fox Tale Part 2", EpicContent.folderName("Fox Tale™: Part/2."))
        assertTrue(GameUpdates.epicChanged("1", "2"))
        assertFalse(GameUpdates.epicChanged("1", "1"))
        assertFalse(GameUpdates.epicChanged(null, "1"))
        assertFalse(GameUpdates.epicChanged("1", ""))
    }

    @Test
    fun sharedChunksAreFetchedOnce() {
        val shared = SharedChunks(maxBytes = 25)
        val fetches = AtomicInteger()
        val slow = { fetches.incrementAndGet(); Thread.sleep(100); ByteArray(10) }
        (1..4).map { thread { shared.get("a", slow) } }.forEach { it.join() }
        assertEquals(1, fetches.get())
        // Past the limit the one unused for longest goes.
        shared.get("b") { ByteArray(10) }
        shared.get("a", slow)
        shared.get("c") { ByteArray(10) }
        shared.get("a", slow)
        assertEquals(1, fetches.get())
        var again = false
        shared.get("b") { again = true; ByteArray(10) }
        assertTrue(again)
        // A failure isn't kept.
        assertFailsWith<IOException> { shared.get("d") { throw IOException("x") } }
        assertEquals(3, shared.get("d") { ByteArray(3) }.size)
    }
}
