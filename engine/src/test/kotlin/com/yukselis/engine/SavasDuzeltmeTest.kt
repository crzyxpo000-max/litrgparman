package com.yukselis.engine

import com.yukselis.engine.combat.CombatAction
import com.yukselis.engine.combat.CombatEngine
import com.yukselis.engine.combat.CombatMath
import com.yukselis.engine.combat.CombatSpec
import com.yukselis.engine.combat.CombatState
import com.yukselis.engine.combat.EnemyMemory
import com.yukselis.engine.combat.EnemyScaling
import com.yukselis.engine.combat.StatusEffects
import com.yukselis.engine.combat.StatusInstance
import com.yukselis.engine.content.ContentLoader
import com.yukselis.engine.content.DirectoryContentSource
import com.yukselis.engine.core.GameMode
import com.yukselis.engine.core.WorldState
import com.yukselis.engine.i18n.Lang
import com.yukselis.engine.story.ActionRejected
import com.yukselis.engine.story.Effect
import com.yukselis.engine.story.EffectApplier
import com.yukselis.engine.story.StoryEngine
import com.yukselis.engine.system.Grade
import com.yukselis.engine.system.Stat
import com.yukselis.engine.system.Stats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/** Savaş incelemesi düzeltmeleri: Konuş/Kaç sınırları, sersemleme, hafıza, ölçekli zarlar, tur hasarı, önbellek. */
class SavasDuzeltmeTest {
    private val engine = StoryEngine(ContentLoader.load(DirectoryContentSource(File("../content"))))
    private val content = engine.content
    private val lang = Lang.TR

    private fun player(level: Int, seed: Long = 1, stat: Int = Stats.BASE_VALUE): WorldState {
        val base = engine.newGame("T", GameMode.NORMAL, seed)
        val grown = stat + (level - 1) * 3 / 8
        val p = base.player.copy(level = level, stats = Stats(Stat.entries.associateWith { grown }), unlockedGrade = Grade.forLevel(level))
        return base.copy(player = p.copy(hp = p.maxHp, mp = p.maxMp))
    }

    private fun spec(vararg enemies: String, flee: String? = "ilk_gece") = CombatSpec(enemies.toList(), win = "ilk_gece", flee = flee)

    private fun start(s: WorldState, spec: CombatSpec) = engine.startCombat(s, spec, lang).state

    private fun act(s: WorldState, a: CombatAction) = engine.combatAction(s, a, lang).state

    // ---- 1: Konuş ----

    @Test
    fun `boss sozle savastan cikarilamaz ve arayuz konusmayi sunmaz`() {
        val boss = content.enemies.values.first { it.boss && it.intelligent }
        // Oyuncu çok üstte: eski kuralda tehdit zarsız başarılıydı (seviye farkı ≥ 5).
        var s = start(player(60, stat = 30), spec("${boss.id}@10"))
        assertNotNull(s.combat)
        assertFalse(engine.combatView(s, lang)!!.enemies.first().talkable)
        for (threaten in listOf(true, false)) {
            s = act(s, CombatAction.Talk(0, threaten))
            val c = s.combat ?: break
            assertFalse(c.enemies.first().gone)
        }
        assertNotNull("boss konuşmayla düşmemeli", s.combat)
        assertFalse(s.hasFlag("yenildi_${boss.id}"))
    }

    @Test
    fun `duello rakibi sozle savastan cikarilamaz`() {
        var s = start(player(60, stat = 30), CombatSpec(listOf("npc:aras_kurt"), win = WorldState.HUB))
        assertFalse(engine.combatView(s, lang)!!.enemies.first().talkable)
        s = act(s, CombatAction.Talk(0, threaten = true))
        assertNotNull(s.combat)
        assertFalse(s.combat!!.enemies.first().gone)
        assertTrue(s.combat!!.log.any { it.prose.tr.contains("söz dinleyecek") })
    }

    @Test
    fun `zeki siradan dusmanla konusulabilir`() {
        val s = start(player(5), spec("cop_avcisi"))
        assertTrue(engine.combatView(s, lang)!!.enemies.first().talkable)
        assertTrue(CombatEngine.talkable(content.enemies.getValue("cop_avcisi")))
        assertFalse(CombatEngine.talkable(content.enemies.getValue("kanal_faresi")))
    }

    // ---- 1, 5: ölçekli eşik zarları ----

    @Test
    fun `esik zari dusuk statlarda eski formulle birebir`() {
        for (stat in 0..20) for (opp in 0..20) for (level in 0..45 step 3) for (d in 1..20) for (t in listOf(8, 12, 14, 15)) {
            assertEquals("stat=$stat opp=$opp lvl=$level d=$d t=$t", d + stat >= t + level / 2, CombatMath.statCheck(d, stat, opp, t, level))
        }
        // Yaralı düşman bonusu zara eklenir.
        assertTrue(CombatMath.statCheck(4, 5, 5, 12, 2, bonus = 4))
        assertFalse(CombatMath.statCheck(4, 5, 5, 12, 2))
        // Korku: d20 + İRD ≥ 15.
        assertFalse(CombatMath.fearCheck(10, 4))
        assertTrue(CombatMath.fearCheck(10, 5))
    }

    @Test
    fun `esik zari yuksek seviyede kendiliginden gecmez`() {
        // Seviye 800, stat 500'e karşı 2000: eski formül (d20 + 500 ≥ 12 + 400) her zaman geçerdi.
        // Ölçek 100 → 5 + d20 ≥ 12 + 4.
        assertFalse(CombatMath.statCheck(10, 500, 2000, CombatMath.PERSUADE_THRESHOLD, 800))
        assertTrue(CombatMath.statCheck(11, 500, 2000, CombatMath.PERSUADE_THRESHOLD, 800))
        // Analiz: 5 + d20 ≥ 8 + 4.
        assertFalse(CombatMath.statCheck(6, 500, 2000, CombatMath.ANALYZE_THRESHOLD, 800))
        assertTrue(CombatMath.statCheck(7, 500, 2000, CombatMath.ANALYZE_THRESHOLD, 800))
        // Dengi stat düşük seviyedeki 20 puan gibi davranır.
        assertTrue(CombatMath.statCheck(1, 2000, 2000, CombatMath.ANALYZE_THRESHOLD, 800))
        // Korku: İRD 600, karşıda 2000 → 6 + d20 ≥ 15; karşı taraf zayıfsa geçer.
        assertFalse(CombatMath.fearCheck(600, 8, 2000))
        assertTrue(CombatMath.fearCheck(600, 9, 2000))
        assertTrue(CombatMath.fearCheck(600, 1, 100))
    }

    // ---- 2: Kaç ----

    @Test
    fun `kacis sahnesi olmayan savastan kacilamaz`() {
        var s = start(player(8, stat = 10), spec("kanal_faresi@8", flee = null))
        val scene = s.sceneId
        assertFalse(engine.combatView(s, lang)!!.canFlee)
        var n = 0
        while (s.combat != null && !s.dead && n++ < 5) s = act(s, CombatAction.Flee)
        assertNotNull("kaçış zafer sahnesini oynatmamalı", s.combat)
        assertEquals(scene, s.sceneId)
        assertEquals(0, s.variable(CombatEngine.VAR_FIGHTS))
    }

    @Test
    fun `kacis gorunumu sahneye ve bossa bakar`() {
        assertTrue(engine.combatView(start(player(8, stat = 10), spec("kanal_faresi@8")), lang)!!.canFlee)
        val hub = CombatSpec(listOf("kanal_faresi@8"), win = WorldState.HUB, flee = WorldState.HUB, lose = WorldState.HUB)
        assertTrue(engine.combatView(start(player(8, stat = 10), hub), lang)!!.canFlee)
        assertFalse(engine.combatView(start(player(18, stat = 12), spec("ogretici_bekcisi")), lang)!!.canFlee)
    }

    // ---- 3: sersemleme ----

    @Test
    fun `iki turluk sersemleme tam iki tur alir`() {
        var s = start(player(4, seed = 21), spec("sis_tazisi"))
        val hp = s.combat!!.enemies.first().hp
        val round = s.combat!!.round
        s = s.copy(combat = s.combat!!.copy(playerStatuses = listOf(StatusInstance(StatusEffects.STUN, 2, fresh = true))))
        s = act(s, CombatAction.Attack(0))
        assertEquals(hp, s.combat!!.enemies.first().hp)
        assertEquals(round + 2, s.combat!!.round)
        assertFalse(s.combat!!.playerHas(StatusEffects.STUN))
    }

    // ---- 4: düşman hafızası ----

    @Test
    fun `dusman hafizasi uc kacista tavanlanir`() {
        val def = content.enemies.getValue("cop_avcisi")
        fun started(fled: Int) = start(player(5).copy(enemyMemory = mapOf("cop_avcisi" to EnemyMemory(fled = fled))), spec("cop_avcisi")).combat!!.enemies.first()
        val capped = started(CombatMath.MEMORY_CAP)
        assertEquals(def.level + 2 * CombatMath.MEMORY_CAP, capped.level)
        val many = started(40)
        assertEquals(capped.level, many.level)
        assertEquals(capped.maxHp, many.maxHp)
        assertEquals(capped.stats, many.stats)
    }

    @Test
    fun `oldurulen turun kacis hafizasi sifirlanir`() {
        var s = player(14, seed = 4, stat = 14).copy(enemyMemory = mapOf("cop_avcisi" to EnemyMemory(fled = 2, spared = 1)))
        s = start(s, spec("cop_avcisi"))
        var n = 0
        while (s.combat != null && s.combat!!.pendingExecution == null && !s.dead && n++ < 200) s = act(s, CombatAction.Attack(0))
        assertNotNull("savaş infaza varmalı", s.combat?.pendingExecution)
        s = act(s, CombatAction.Execute(CombatEngine.EXEC_CLEAN))
        assertTrue(s.hasFlag("yenildi_cop_avcisi"))
        assertEquals(EnemyMemory(fled = 0, spared = 1), s.enemyMemory["cop_avcisi"])
    }

    // ---- 6: oyuncuda tur hasarı ----

    @Test
    fun `oyuncudaki tur hasari tam suresi kadar isler`() {
        var s = start(player(5, seed = 7), spec("sis_tazisi"))
        s = s.copy(combat = s.combat!!.copy(playerStatuses = listOf(StatusInstance(StatusEffects.POISON, 2, power = 1, fresh = true))))
        fun poison(st: WorldState) = st.combat!!.playerStatuses.firstOrNull { it.effect == StatusEffects.POISON }
        s = act(s, CombatAction.Defend)
        assertEquals(1, poison(s)?.turns)
        s = act(s, CombatAction.Defend)
        assertNull("2 turluk zehir 2 kez işleyip bitmeli", poison(s))
    }

    @Test
    fun `eylemi etkileyen taze durum ilk tur sonunda dusmez`() {
        var s = start(player(5, seed = 7), spec("sis_tazisi"))
        s = s.copy(combat = s.combat!!.copy(playerStatuses = listOf(StatusInstance(StatusEffects.BLIND, 1, fresh = true))))
        s = act(s, CombatAction.Defend)
        assertTrue(s.combat!!.playerHas(StatusEffects.BLIND))
        s = act(s, CombatAction.Defend)
        assertFalse(s.combat!!.playerHas(StatusEffects.BLIND))
    }

    // ---- 7: fırlatılan eşya ----

    private fun thrown(guarding: Boolean): Triple<Int, Int, String> {
        val fire = content.enemies.values.first { it.weakness == "ates" && !it.boss }
        var s = engine.applyEffects(player(200, seed = 31), listOf(Effect.AddItem("ates_sisesi", 1)), lang).state
        s = start(s, spec("${fire.id}@200"))
        s = s.copy(combat = s.combat!!.copy(enemies = s.combat!!.enemies.map { it.copy(guarding = guarding, statuses = emptyList()) }))
        val before = s.combat!!.enemies.first().hp
        s = act(s, CombatAction.UseItem("ates_sisesi", 0))
        val line = s.combat!!.log.last { it.numbers?.en?.startsWith("−") == true }.numbers!!.en
        val logged = line.removePrefix("−").takeWhile { it.isDigit() }.toInt()
        return Triple(before - s.combat!!.enemies.first().hp, logged, line)
    }

    @Test
    fun `firlatilan esyanin gunlugu uygulanan hasari ve zaafi gosterir`() {
        val (dealt, logged, line) = thrown(guarding = false)
        assertTrue(dealt > 0)
        assertEquals(dealt, logged)
        assertTrue(line, line.contains("WEAK SPOT"))
    }

    @Test
    fun `firlatilan esya savunan dusmana yarim hasar verir`() {
        val open = thrown(guarding = false).first
        val (dealt, logged, _) = thrown(guarding = true)
        assertEquals(dealt, logged)
        assertTrue("açık $open, savunmada $dealt", dealt * 2 in (open - 2)..(open + 2))
    }

    // ---- 8: yoldaş beklemesi ----

    @Test
    fun `yoldas beklemesi dustugu turda kullanilir`() {
        var s = engine.newGame("T", GameMode.NORMAL, 1)
        s = s.copy(sceneId = "ilk_sabah", day = 1)
        s = engine.throughBriefing(engine.choose(s, "gune_basla", lang).state)
        s = engine.applyEffects(s, listOf(Effect.JoinParty("deniz_arman")), lang).state
        s = start(s, CombatSpec(listOf("sis_tazisi"), win = WorldState.HUB, flee = WorldState.HUB))
        val c = s.combat!!
        assertEquals("deniz_arman", c.allies.single().npc)
        // Koruyucu: oyuncunun canı %50'nin altında; beklemesi 1 kalmış.
        s = s.copy(
            player = s.player.copy(hp = s.player.maxHp / 3),
            combat = c.copy(allies = c.allies.map { it.copy(cooldown = 1, down = false, hp = it.maxHp) }, playerStatuses = emptyList()),
        )
        s = act(s, CombatAction.Defend)
        // Bekleme bu tur 0'a düştü: kalkan atıldı ve bekleme yeniden 3.
        assertEquals(3, s.combat!!.allies.single().cooldown)
    }

    // ---- 9: boş savaş ----

    @Test
    fun `dusmansiz savas baslamaz`() {
        try {
            start(player(5), CombatSpec(emptyList(), win = "ilk_gece"))
            fail("Boş düşman listesi reddedilmeli")
        } catch (_: ActionRejected) {
        }
    }

    // ---- 10: ölçekli tanım önbelleği ----

    @Test
    fun `olcekli dusman tanimi bir kez uretilir`() {
        val combat = CombatEngine(content, EffectApplier(content))
        val s = player(5)
        val a = combat.enemyDef("kanal_faresi@40", s)
        assertSame(a, combat.enemyDef("kanal_faresi@40", s))
        assertEquals(EnemyScaling.scale(content.enemies.getValue("kanal_faresi"), 40), a)
        val pinned = combat.enemyDef("kanal_faresi@40^S", s)!!
        assertEquals(Grade.S, pinned.grade)
        assertSame(pinned, combat.enemyDef("kanal_faresi@40^S", s))
        assertNull(combat.enemyDef("yok_boyle_dusman@40", s))
        assertNull(combat.enemyDef("kanal_faresi@dunya", s))
        // NPC tanımı duruma bağlıdır: saklanmaz, seviyeyi izler.
        val npc = s.npcs.getValue("aras_kurt")
        val leveled = s.copy(npcs = s.npcs + ("aras_kurt" to npc.copy(level = 77)))
        assertEquals(77, combat.enemyDef("npc:aras_kurt", leveled)!!.level)
        assertEquals(78, combat.enemyDef("npc:aras_kurt", leveled.copy(npcs = leveled.npcs + ("aras_kurt" to npc.copy(level = 78))))!!.level)
    }

    // ---- 11: günlük ve otomatik eylem ----

    @Test
    fun `cumle basi buyutme eski duzenli ifadeyle ayni`() {
        val old = Regex("(^|[.!?]\\s+)([a-z])")
        val samples = listOf(
            "the Sewer Rat staggers. it falls!  now what? fine.",
            "Already fine. Still fine.",
            "",
            " leading space. then text",
            "no.space.here and e.g. this",
            "quote. \"inner\" stays. çok. ünlü",
            "tabs.\tnext\nline. end",
        )
        for (t in samples) {
            assertEquals(old.replace(t) { m -> m.groupValues[1] + m.groupValues[2].uppercase() }, CombatEngine.capitalizeSentences(t))
        }
        val same = "Nothing to do."
        assertSame(same, CombatEngine.capitalizeSentences(same))
    }

    @Test
    fun `gunluk kirk satirda tavanlanir ve son satirlar kalir`() {
        var s = start(player(30, seed = 9, stat = 30), spec("kanal_faresi@30"))
        var n = 0
        var full = false
        while (s.combat != null && !s.dead && n++ < 60) {
            val before = s.combat!!.log
            s = act(s, CombatAction.Defend)
            val log = s.combat?.log ?: break
            assertTrue(log.size <= CombatState.LOG_LIMIT)
            // Eylemin satırları sona eklenir: savunma satırı bu eylemde yazılanların ilki.
            val added = if (before.size < CombatState.LOG_LIMIT) log.drop(before.size) else log.takeLast(2)
            assertTrue(added.isNotEmpty())
            assertTrue(log.any { it.prose == content.texts.format("savas_savunma") })
            if (log.size == CombatState.LOG_LIMIT) full = true
        }
        assertTrue("günlük tavana ulaşmalı", full)
    }

    @Test
    fun `otomatik eylem cantadaki en guclu iksiri secer`() {
        var s = engine.applyEffects(
            player(8, stat = 10),
            listOf(Effect.AddItem("kucuk_iyilesme_iksiri", 2), Effect.AddItem("buyuk_iyilesme_iksiri", 1), Effect.AddItem("mana_iksiri", 1)),
            lang,
        ).state
        s = start(s, spec("kanal_faresi@8"))
        s = s.copy(player = s.player.copy(hp = s.player.maxHp / 5), combat = s.combat!!.copy(minorUsed = false))
        assertEquals(CombatAction.UseItem("buyuk_iyilesme_iksiri"), engine.autoCombatAction(s))
        val none = s.copy(player = s.player.copy(inventory = mapOf("mana_iksiri" to 1)))
        assertTrue(engine.autoCombatAction(none) !is CombatAction.UseItem)
    }
}
