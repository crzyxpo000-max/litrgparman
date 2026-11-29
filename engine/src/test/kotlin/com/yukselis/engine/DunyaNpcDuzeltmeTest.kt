package com.yukselis.engine

import com.yukselis.engine.content.ContentLoader
import com.yukselis.engine.content.DirectoryContentSource
import com.yukselis.engine.core.GameMode
import com.yukselis.engine.core.Rng
import com.yukselis.engine.core.WorldState
import com.yukselis.engine.i18n.Lang
import com.yukselis.engine.npc.Memory
import com.yukselis.engine.npc.NpcStatus
import com.yukselis.engine.npc.ThresholdKind
import com.yukselis.engine.story.Effect
import com.yukselis.engine.story.EffectApplier
import com.yukselis.engine.story.StoryEngine
import com.yukselis.engine.system.Grade
import com.yukselis.engine.world.ChapterPhase
import com.yukselis.engine.world.ChapterTable
import com.yukselis.engine.world.EventDef
import com.yukselis.engine.world.Gate
import com.yukselis.engine.world.HubAction
import com.yukselis.engine.world.Mission
import com.yukselis.engine.world.MissionKind
import com.yukselis.engine.world.Seed
import com.yukselis.engine.world.WorldEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Dünya ve NPC motoru incelemesinin düzeltmeleri: bölüm açılışında keşiften çağrı, üs bölgesinde kapı, son eylemde
 * sakin günler, kat anı zarı, bölge sırası, giden NPC, ulaşılamayan tohum, bedensiz tanık, havuz önbelleği.
 */
class DunyaNpcDuzeltmeTest {
    private val content = ContentLoader.load(DirectoryContentSource(File("../content")))
    private val engine = StoryEngine(content)
    private val world = engine.world
    private val director = world.director
    private val npc = engine.npcEngine
    private val lang = Lang.TR

    private fun atHub(seed: Long = 1): WorldState {
        var s = engine.newGame("T", GameMode.NORMAL, seed)
        s = s.copy(sceneId = "ilk_sabah", day = 1)
        return world.enterHub(engine.throughBriefing(engine.choose(s, "gune_basla", lang).state)).state
    }

    /** Hikayenin kendiliğinden araya girmediği sade bir üs anı: ana yay düğümleri görülmüş, tohum yok. */
    private fun quiet(s: WorldState, day: Int, phase: ChapterPhase): WorldState = s.copy(
        sceneId = WorldState.HUB, day = day, chapterPhase = phase, seeds = emptyList(), mission = null, region = world.base(s),
        dayState = s.dayState.copy(
            seen = s.dayState.seen + content.events.values.filter { it.mainArcDay != null }.map { it.id },
            forcedLock = false, currentEvent = null, hand = emptyList(), slotsLeft = 3, slotsTotal = 3,
        ),
    )

    private fun exploring(s: WorldState, region: String): WorldState =
        s.copy(mission = Mission(MissionKind.EXPLORE, region, emptyList(), s.day), region = region)

    private val field = "harabe_carsi"

    // ---- 1. Bölüm açılışı ve keşif ----

    @Test
    fun `yeni bolumun acilis gununde kesifteki oyuncu usse cagrilir ve brifing oynanir`() {
        val ch2 = content.chapters.get(2)!!
        val s = exploring(quiet(atHub(), ch2.open - 1, ChapterPhase.DONE), field)
        val morning = world.startDay(s, advance = true)
        assertEquals(ch2.open, morning.state.day)
        assertNull("keşif biter", morning.state.mission)
        assertEquals(world.base(s), morning.state.region)
        assertTrue(morning.notices.any { it.title == content.texts.format("bolum_cagri") })
        val hub = world.enterHub(morning.state).state
        assertEquals(2, hub.chapter)
        assertTrue("brifing gününde oynanır: ${hub.dayState.currentEvent}", hub.dayState.currentEvent in ch2.brief)
        // Bölüm açılmadan önce kimse çağrılmaz.
        val early = exploring(quiet(atHub(), ch2.open - 3, ChapterPhase.DONE), field)
        assertNotNull(world.startDay(early, advance = true).state.mission)
        // Darboğaz üste bekliyorsa (AFTER) da çağrılır: yoksa takılma koruması darboğazı atlardı.
        val bottleneck = exploring(quiet(atHub(), ch2.open - 1, ChapterPhase.AFTER), field)
        assertNull(world.startDay(bottleneck, advance = true).state.mission)
    }

    @Test
    fun `gec acilan bolum ayni giriste atlanmaz ama takilma korumasi surer`() {
        val ch2 = content.chapters.get(2)!!
        val late = ch2.end + WorldEngine.STUCK_DAYS + 1
        // Bölüm 1 bitti, oyuncu üsse Bölüm 2'nin bitişinden çok sonra dönüyor.
        var s = world.enterHub(quiet(atHub(), late, ChapterPhase.DONE)).state
        assertEquals("Bölüm 2 açılır, Bölüm 3'e atlanmaz", 2, s.chapter)
        // Sonraki üs anlarında da (brifing sürerken) atlanmaz.
        s = world.enterHub(s.copy(sceneId = WorldState.HUB, dayState = s.dayState.copy(forcedLock = true, currentEvent = null))).state
        assertEquals(2, s.chapter)
        // Koruma duruyor: açılıştan da STUCK_DAYS geçtiyse bitmemiş bölüm yine ilerler; yeni açılan bölüm yine atlanmaz.
        val stuck = world.enterHub(quiet(s, late + WorldEngine.STUCK_DAYS + 1, s.chapterPhase)).state
        assertEquals(3, stuck.chapter)
    }

    // ---- 2. Üs bölgesinde kapı ----

    @Test
    fun `us bolgesinde kapi dogmaz, eski kayittaki kapi cezasiz kalkar`() {
        val base = quiet(atHub(), 3, ChapterPhase.PREP)
        val home = world.base(base)!!
        val r = base.regions.getValue(home)
        val old = base.copy(regions = base.regions + (home to r.copy(gates = listOf(Gate(90, Grade.F, listOf("diken_domuzu"), 1, 2)))))
        val day = world.startDay(old, advance = true)
        val after = day.state.regions.getValue(home)
        assertTrue(after.gates.isEmpty())
        assertEquals("taşma cezası yok", r.danger, after.danger)
        assertEquals(old.variable(WorldEngine.OVERFLOW_VAR), day.state.variable(WorldEngine.OVERFLOW_VAR))
        assertFalse(day.notices.any { it.title == content.texts.formatL("kapi_tasti", "region" to world.regionName(home)) })
        // Günler geçse de üs bölgesinde kapı açılmaz; öteki bölgelerde açılır.
        var s = base
        var elsewhere = false
        repeat(40) {
            s = world.startDay(s.copy(day = 3), advance = true).state
            assertTrue(s.regions.getValue(home).gates.isEmpty())
            elsewhere = elsewhere || s.regions.any { it.key != home && it.value.gates.isNotEmpty() }
        }
        assertTrue(elsewhere)
    }

    // ---- 3. Son eylem sakin günleri başlatmaz ----

    @Test
    fun `biten bolumde gunun son eylemi gunleri kendiliginden gecirmez`() {
        val s = quiet(atHub(), 5, ChapterPhase.DONE).let { it.copy(dayState = it.dayState.copy(slotsLeft = 1, slotsTotal = 3)) }
        val after = engine.hubAction(s, HubAction.Train, lang).state
        assertEquals("gün Kamp'la biter", 5, after.day)
        assertEquals(0, after.dayState.slotsLeft)
        assertTrue(HubAction.Camp in world.legalActions(after))
    }

    // ---- 4. Kat anı zarı ----

    @Test
    fun `hizli tirmanisin varyant zari duruma yazilir`() {
        val tower = content.tower!!
        val gamma = Rng(0L).apply { nextLong() }.state
        val start = atHub()
        for (seed in 1L..12L) {
            val s = start.copy(
                day = 250, chapter = 12, chapterPhase = ChapterPhase.PREP, region = tower.region, seeds = emptyList(), rngState = seed * 104729,
                mission = Mission(MissionKind.EXPLORE, tower.region, emptyList(), 250),
                flags = start.flags + "kule_acik",
                // Bugünün kat anı kullanılmış: an zarı atılmaz, geriye yalnız varyant zarı kalır.
                vars = start.vars + mapOf(EffectApplier.TOWER_VAR to 30, WorldEngine.MOMENT_DAY_VAR to 251),
                player = start.player.copy(level = 500, hp = start.player.maxHp),
                dayState = start.dayState.copy(
                    slotsLeft = 4, slotsTotal = 4, forcedLock = true, hand = emptyList(),
                    seen = start.dayState.seen + (31..39).map { WorldEngine.FIRST_CLEAR_PREFIX + it },
                ),
            )
            val fast = engine.hubAction(s, HubAction.FastClimb, lang).state
            assertEquals(WorldEngine.FAST_EVENT, fast.dayState.currentEvent)
            // Varyant, kayıtlı durumdan bir önceki zardır: çekiliş duruma işlenmiş (aynı zar yeniden kullanılmaz).
            assertEquals(Rng(fast.rngState - gamma).nextInt(3), fast.variable(WorldEngine.FAST_VARIANT_VAR))
        }
    }

    // ---- 5. Bölge sırası ----

    @Test
    fun `gun basi bolge esleme sirasindan bagimsizdir`() {
        var a = quiet(atHub(), 3, ChapterPhase.PREP)
        var b = a.copy(regions = a.regions.entries.reversed().associate { it.key to it.value })
        assertNotEquals(a.regions.keys.toList(), b.regions.keys.toList())
        var gates = 0
        repeat(30) {
            val ra = world.startDay(a.copy(day = 3), advance = true)
            val rb = world.startDay(b.copy(day = 3), advance = true)
            assertEquals(ra.state, rb.state)
            assertEquals(ra.notices, rb.notices)
            a = ra.state
            // Sonraki tur yine ters sırayla başlasın.
            b = rb.state.copy(regions = rb.state.regions.entries.reversed().associate { it.key to it.value })
            gates += a.regions.values.sumOf { it.gates.size }
        }
        assertTrue("kapı doğmuş olmalı (zar tüketildi)", gates > 0)
    }

    // ---- 6. Giden NPC ----

    @Test
    fun `sehirden giden npc'nin yalani ortaya cikmaz`() {
        val id = "aras_kurt"
        val told = engine.applyEffects(atHub(), listOf(Effect.TellLie(id, "deniz_plan_yalani"), Effect.MeetNpc(id)), lang).state
        val gone = npc.update(told, id) { it.copy(status = NpcStatus.GONE) }
        for (r in 1L..200L) {
            val next = npc.dailyTick(gone.copy(rngState = r)).state
            assertTrue(next.npcs.getValue(id).memories.none { it.id.startsWith(Memory.LIE_REVEALED_PREFIX) })
            assertTrue(next.seeds.none { it.eventId.startsWith(ThresholdKind.LIE.genericEvent) })
        }
        // Şehirdeyse çıkar (karşılaştırma).
        assertTrue((1L..200L).any { r -> npc.dailyTick(told.copy(rngState = r)).state.seeds.any { it.npc == id } })
    }

    @Test
    fun `giden npc'nin esik tohumu ve yoldas olmayanin yoldas esigi kurur`() {
        val s = quiet(atHub(), 6, ChapterPhase.PREP)
        val aras = "aras_kurt"
        val deniz = "deniz_arman"
        val betrayal = Seed(ThresholdKind.BETRAYAL.genericEvent, s.day, null, aras)
        val personal = Seed(ThresholdKind.PERSONAL.genericEvent, s.day, null, deniz)
        val later = Seed(ThresholdKind.BETRAYAL.genericEvent, s.day + 5, null, aras)
        val active = npc.update(npc.update(s, aras) { it.copy(status = NpcStatus.ACTIVE, known = true) }, deniz) { it.copy(companion = true, known = true) }
            .copy(seeds = listOf(betrayal, personal, later))
        assertEquals(emptyList<Seed>(), director.witheredSeeds(active))
        // Aras gitti: vadesi gelen eşik tohumu düşer (vadesi gelmeyen bekler: dönebilir).
        val gone = npc.update(active, aras) { it.copy(status = NpcStatus.GONE) }
        assertEquals(listOf(betrayal), director.witheredSeeds(gone))
        // Deniz artık yoldaş değil: kişisel görev eşiği düşer; ihanet (yoldaşlık istemez) kalır.
        val left = npc.update(active, deniz) { it.copy(companion = false) }
        assertEquals(listOf(personal), director.witheredSeeds(left))
        assertEquals(ThresholdKind.PERSONAL, director.thresholdKindOf("esik_kisisel", deniz))
        assertNull("devam olayı eşik türü değildir", director.thresholdKindOf("esik_kisisel_son", deniz))
    }

    // ---- 7. "Yoldaş ayrıldı" yalnız yoldaşa ----

    @Test
    fun `npc_gitti yalniz yoldas icin ayrildi der, gitmis ya da olu npc'ye dokunmaz`() {
        val s = atHub()
        val id = "aras_kurt"
        val stranger = npc.update(s, id) { it.copy(companion = false, status = NpcStatus.ACTIVE) }
        val r1 = npc.leave(stranger, id, gone = true)
        assertEquals(NpcStatus.GONE, r1.state.npcs.getValue(id).status)
        assertTrue("yoldaş değildi: bildirim yok", r1.notices.isEmpty())
        val r2 = npc.leave(r1.state, id, gone = true)
        assertEquals(r1.state, r2.state)
        assertTrue(r2.notices.isEmpty())
        val dead = npc.update(s, id) { it.copy(status = NpcStatus.DEAD) }
        val r3 = npc.leave(dead, id, gone = true)
        assertEquals(dead, r3.state)
        assertTrue(r3.notices.isEmpty())
        val mate = npc.update(s, id) { it.copy(companion = true, status = NpcStatus.ACTIVE) }
        val r4 = npc.leave(mate, id, gone = true)
        assertEquals(1, r4.notices.size)
        assertFalse(r4.state.npcs.getValue(id).companion)
        assertEquals(NpcStatus.GONE, r4.state.npcs.getValue(id).status)
    }

    // ---- 8. Ulaşılamayan bölgedeki tohum ----

    private fun elsewhereEvent(s: WorldState, reachable: Boolean): EventDef {
        val home = world.base(s)
        return content.events.values.sortedBy { it.id }.first { e ->
            e.npcs.isEmpty() && e.condition == null && e.regions.isEmpty() && e.id !in s.dayState.seen && e.id !in content.chapters.managed &&
                e.where.isNotEmpty() && e.where.none { it == ChapterTable.BASE || it == ChapterTable.ANYWHERE || it == home } &&
                e.where.all { it in content.regions && world.canTravel(s, it) == reachable }
        }
    }

    @Test
    fun `sabri dolan ilk tohum ulasilamazsa siradaki gidilebilen acilir`() {
        val s = quiet(atHub(), 10, ChapterPhase.PREP)
        val far = elsewhereEvent(s, reachable = false)
        val near = elsewhereEvent(s, reachable = true)
        val waiting = s.copy(seeds = listOf(Seed(far.id, 1), Seed(near.id, 2)))
        assertEquals(listOf(far.id, near.id), director.dueElsewhere(waiting).map { it.eventId })
        val hub = world.enterHub(waiting).state
        assertEquals(MissionKind.SIDE, hub.mission?.kind)
        assertTrue(hub.mission!!.region in near.where)
    }

    @Test
    fun `ulasilamayan tohum sakin gunleri durdurmaz`() {
        val s = quiet(atHub(), 5, ChapterPhase.DONE)
        val far = elsewhereEvent(s, reachable = false)
        val waiting = s.copy(seeds = listOf(Seed(far.id, 1)))
        assertEquals(1, director.dueElsewhere(waiting).size)
        val rested = world.restUntilNextChapter(waiting, mutableListOf())
        assertNotNull(rested)
        assertTrue(rested!!.state.day > 5)
    }

    // ---- 9. Bedensiz tanık ----

    @Test
    fun `aciga vurma bedensiz sesin iliskisini degistirmez`() {
        val echo = content.npcs.values.first { it.presentWhen != null }.id
        val s = atHub().let { it.copy(flags = it.flags + "yanki_bagi") }
        assertTrue(echo in npc.present(s))
        val body = "deniz_arman"
        val with = npc.update(s, body) { it.copy(companion = true, known = true) }
        val after = npc.onReveal(with, 10).state
        assertEquals(with.npcs.getValue(echo).relation, after.npcs.getValue(echo).relation)
        assertNotEquals(with.npcs.getValue(body).relation, after.npcs.getValue(body).relation)
    }

    // ---- 10–12. Önbellekler aynı sonucu verir ----

    @Test
    fun `aday havuzu onbellegi eski taramayla ayni listeyi verir`() {
        val start = atHub()
        val states = listOf(
            start,
            quiet(start, 8, ChapterPhase.PREP),
            exploring(quiet(start, 8, ChapterPhase.PREP), field),
            quiet(start, 40, ChapterPhase.PREP).copy(chapter = 4),
            exploring(quiet(start, 120, ChapterPhase.PREP).copy(chapter = 8), "kule_dibi"),
            quiet(start, 260, ChapterPhase.DONE).copy(chapter = 12),
        )
        for (s in states) for (anywhere in listOf(false, true)) {
            val old = content.events.values
                .filter { !it.seedOnly && !it.camp && it.mainArcDay == null && it.id !in content.chapters.managed && director.eligible(s, it, anywhere) }
                .sortedBy { it.id }
                .map { it to director.score(s, it) }
            assertEquals("gün ${s.day} anywhere=$anywhere", old, director.candidates(s, anywhere))
        }
        for (s in states) {
            assertEquals(director.candidates(s), director.here(s, director.candidates(s, anywhere = true)))
            // Aynı zar, aynı el.
            val a = Rng(77)
            val b = Rng(77)
            assertEquals(director.deal(s, a, n = 3), director.dealFrom(director.here(s, director.candidates(s, anywhere = true)), b, 3))
            assertEquals(a.state, b.state)
        }
        assertTrue(states.any { director.candidates(it).isNotEmpty() })
    }

    @Test
    fun `bolum dizini dogrusal taramayla ayni`() {
        val t = content.chapters
        for (no in -1..(t.chapters.maxOf { it.no } + 2)) {
            assertEquals(t.chapters.firstOrNull { it.no == no }, t.get(no))
            assertEquals(t.chapters.firstOrNull { it.no > no }, t.next(no))
        }
    }

    @Test
    fun `tohum kosulu json olarak okunur, bozuk kosul tutmaz`() {
        val s = atHub().let { it.copy(flags = it.flags + "a", vars = it.vars + ("x" to 3)) }
        fun holds(raw: String?) = director.seedConditionHolds(s, Seed("yabanci_minnet", s.day, raw))
        assertTrue(holds(null))
        assertTrue(holds("""{"bayrak":"a"}"""))
        assertFalse(holds("""{"bayrak":"b"}"""))
        // İçerik ayrıştırıcısı sayıları metin olarak, NPC motoru sayı olarak yazar: ikisi de okunur.
        assertTrue(holds("""{"degisken_min":{"x":"3"},"bayrak_yok":["b","c"]}"""))
        assertTrue(holds("""{"degisken_min":{"x":3}}"""))
        assertFalse(holds("""{"degisken_min":{"x":4}}"""))
        assertTrue(holds("""{"herhangi":[{"bayrak":"b"},{"bayrak":"a"}]}"""))
        assertFalse(holds("""{"iliski_max":{"deniz_arman":{"guven":-40}}}"""))
        assertFalse(holds("bu bir koşul değil"))
        assertFalse(holds("""{"bilinmeyen_anahtar": 1}"""))
        assertFalse(holds("""["bayrak"]"""))
    }
}
