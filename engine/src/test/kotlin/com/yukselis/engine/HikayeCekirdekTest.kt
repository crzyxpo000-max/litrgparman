package com.yukselis.engine

import com.yukselis.engine.combat.CombatSpec
import com.yukselis.engine.content.ContentLoader
import com.yukselis.engine.content.DirectoryContentSource
import com.yukselis.engine.core.GameMode
import com.yukselis.engine.core.HistoryEntry
import com.yukselis.engine.core.PromptKind
import com.yukselis.engine.core.ShownParts
import com.yukselis.engine.core.SkillState
import com.yukselis.engine.core.WorldState
import com.yukselis.engine.i18n.Lang
import com.yukselis.engine.save.SaveCodec
import com.yukselis.engine.story.ActionRejected
import com.yukselis.engine.story.Effect
import com.yukselis.engine.story.EffectApplier
import com.yukselis.engine.story.StoryEngine
import com.yukselis.engine.system.Affinity
import com.yukselis.engine.system.Grade
import com.yukselis.engine.system.Progression
import com.yukselis.engine.system.Stat
import com.yukselis.engine.world.ChapterPhase
import com.yukselis.engine.world.Gate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Hikaye/çekirdek inceleme düzeltmeleri: savaşta Çanta'dan eşya, Döngü başlangıç canı, bayat istemler, geçmiş
 * pasajların o anki metni, perde değişiminde Dikkat eşikleri, evrimde çift ceza, sınıf teklifi/evrim sırası,
 * kapı düşman adları, operasyon bilgisi önbelleği, ayrı geçmiş görünümü.
 */
class HikayeCekirdekTest {
    private val content = ContentLoader.load(DirectoryContentSource(File("../content")))
    private val engine = StoryEngine(content)
    private val lang = Lang.TR

    private fun fresh(): WorldState = engine.newGame("Test", GameMode.NORMAL, seed = 42)

    private fun apply(state: WorldState, vararg effects: Effect): WorldState = engine.applyEffects(state, effects.toList(), lang).state

    private fun xpForLevel(level: Int): Long = (1 until level).sumOf { Progression.xpToNext(it) }

    private fun atHub(seed: Long = 1): WorldState {
        var s = engine.newGame("T", GameMode.NORMAL, seed)
        s = s.copy(sceneId = "ilk_sabah", day = 1)
        s = engine.throughBriefing(engine.choose(s, "gune_basla", lang).state)
        return engine.world.enterHub(s).state
    }

    private fun rejected(block: () -> Unit) {
        try {
            block()
            fail("ActionRejected bekleniyordu")
        } catch (_: ActionRejected) {
        }
    }

    // ---- 1: savaşta / ölüyken / oyun bitince Çanta'dan eşya kullanılamaz ----

    @Test
    fun `savasta olunce ve oyun bitince cantadan esya kullanilamaz`() {
        val potion = "kucuk_iyilesme_iksiri"
        var s = apply(fresh(), Effect.AddItem(potion, 2))
        s = s.copy(player = s.player.copy(hp = 10))
        // Savaş dışında serbest.
        val healed = engine.useItem(s, potion, lang).state
        assertTrue(healed.player.hp > 10)
        assertEquals(1, healed.player.itemCount(potion))

        val fighting = engine.startCombat(s, CombatSpec(listOf("kanal_faresi"), win = "ilk_gece", flee = "ilk_gece"), lang).state
        assertNotNull(fighting.combat)
        rejected { engine.useItem(fighting, potion, lang) }
        rejected { engine.useItem(s.copy(dead = true), potion, lang) }
        rejected { engine.useItem(s.copy(ended = true), potion, lang) }
    }

    // ---- 2: Döngü (New Game+) tam can ve manayla başlar ----

    @Test
    fun `yeni dongu stat bonusundan sonra tam can ve manayla baslar`() {
        val base = engine.newGame("T", GameMode.NORMAL, 3)
        val plus = engine.newGame("T", GameMode.NORMAL, 3, previousGames = 1, newGamePlus = true)
        assertEquals(base.player.stats[Stat.END] + StoryEngine.NG_PLUS_STATS, plus.player.stats[Stat.END])
        assertTrue(plus.player.maxHp > base.player.maxHp)
        assertEquals(plus.player.maxHp, plus.player.hp)
        assertEquals(plus.player.maxMp, plus.player.mp)
    }

    // ---- 3: girdisi giden yetenek evrimi / kaynaştırma istemi kuyruktan düşer ----

    private fun fusionReady(): WorldState {
        var s = apply(fresh(), Effect.GrantSkill("alev_oku"), Effect.GrantSkill("ruzgar_adimi"), Effect.AddVar("hareketli_atis", 100))
        s = s.copy(player = s.player.copy(skills = s.player.skills.map { it.copy(level = 10) }), prompts = emptyList())
        s = apply(s, Effect.AddVar("x", 0))
        assertTrue(s.prompts.any { it.kind == PromptKind.FUSION })
        assertTrue(s.prompts.any { it.kind == PromptKind.SKILL_EVOLUTION && it.subject == "alev_oku" })
        return s
    }

    @Test
    fun `yetenek evrilince ayni yetenegin kaynastirma istemi kuyruktan duser`() {
        var s = fusionReady()
        val evo = s.prompts.first { it.kind == PromptKind.SKILL_EVOLUTION && it.subject == "alev_oku" }
        s = s.copy(prompts = listOf(evo) + (s.prompts - evo))
        s = engine.resolvePrompt(s, content.skills.getValue("alev_oku").evolutions.first(), lang).state
        assertTrue(s.prompts.none { it.kind == PromptKind.FUSION })
        // Öteki girdinin kendi evrim istemi geçerli kalır.
        assertTrue(s.prompts.any { it.kind == PromptKind.SKILL_EVOLUTION && it.subject == "ruzgar_adimi" } ||
            content.skills.getValue("ruzgar_adimi").evolutions.size != 2)
        assertTrue(s.prompts.none { it.kind == PromptKind.SKILL_EVOLUTION && it.subject == "alev_oku" })
    }

    @Test
    fun `kaynastirma kabul edilince girdilerin evrim istemleri kuyruktan duser`() {
        var s = fusionReady()
        val fusion = s.prompts.first { it.kind == PromptKind.FUSION }
        s = s.copy(prompts = listOf(fusion) + (s.prompts - fusion))
        s = engine.resolvePrompt(s, PromptKind.ACCEPT, lang).state
        assertNotNull(s.player.skill("kuyruklu_yildiz_atisi"))
        assertTrue(s.prompts.none { it.kind == PromptKind.SKILL_EVOLUTION && it.subject in setOf("alev_oku", "ruzgar_adimi") })
        assertTrue(s.prompts.none { it.kind == PromptKind.FUSION })
    }

    // ---- 4: geçmiş pasajlar seçim anındaki metni gösterir ----

    @Test
    fun `gecmis pasaj sonradan degisen bayraktan etkilenmez`() {
        // Deniz'in eli tutulmadı: "yapayalnızsın" paragrafı görünür.
        var s = fresh().copy(sceneId = "ogretici_uyanis")
        val alone = "yapayalnızsın"
        assertTrue(engine.view(s, lang).current.paragraphs.any { alone in it })
        s = engine.choose(s, "ciglige_kos", lang).state
        val entry = s.history.last()
        assertEquals("ogretici_uyanis", entry.sceneId)
        assertNotNull(entry.shown)
        // Bayrak sonradan konsa da geçmiş değişmez.
        val later = s.copy(flags = s.flags + "deniz_el_tutuldu")
        val past = engine.history(later, lang).last()
        assertTrue(past.paragraphs.any { alone in it })
        assertFalse(past.paragraphs.any { "hâlâ bir eli sıkıyor" in it })
        // Eski kayıt (görünen parçalar bilinmiyor): eskisi gibi şimdiki duruma göre çizilir.
        val old = later.copy(history = later.history.map { it.copy(shown = null) })
        val legacy = engine.history(old, lang).last()
        assertTrue(legacy.paragraphs.any { "hâlâ bir eli sıkıyor" in it })
        assertFalse(legacy.paragraphs.any { alone in it })
    }

    @Test
    fun `susturulan yanki gecmisteki sozlerini silmez`() {
        var s = fresh().copy(sceneId = "ilk_canavar_yenilgi")
        s = s.copy(flags = s.flags + WorldState.ECHO_BOND)
        val line = "ilk dersin bu olsun"
        assertTrue(engine.view(s, lang).current.insights.any { line in it.text })
        s = engine.choose(s, "kalk", lang).state
        val silenced = s.copy(flags = s.flags + WorldState.ECHO_SILENCED)
        assertFalse(silenced.hasFlag(WorldState.ECHO_BOND))
        assertTrue(engine.history(silenced, lang).last().insights.any { line in it.text })
    }

    @Test
    fun `gecmisin gorunen parcalari kayda girer ve eski kayit acilir`() {
        var s = fresh().copy(sceneId = "ogretici_uyanis")
        s = engine.choose(s, "ciglige_kos", lang).state
        assertNotNull(s.history.last().shown)
        val decoded = SaveCodec.decode(SaveCodec.encode(s, 1L)).state
        assertEquals(s.history, decoded.history)
        assertEquals(s, decoded)

        // Elle kurulmuş girdi: üç liste de korunur, boş liste "bilinmiyor"a dönmez.
        val manual = s.copy(history = listOf(HistoryEntry("ogretici_uyanis", "ciglige_kos", "deniz_arman", ShownParts(listOf(1, 3), emptyList(), listOf(0)))))
        assertEquals(manual.history, SaveCodec.decode(SaveCodec.encode(manual, 1L)).state.history)
        val empty = s.copy(history = listOf(HistoryEntry("ogretici_uyanis", "ciglige_kos", null, ShownParts())))
        assertEquals(empty.history, SaveCodec.decode(SaveCodec.encode(empty, 1L)).state.history)

        // Bu alandan önceki biçim: "p/i/n" anahtarları yok → shown = null, sürüm aynı.
        val oldJson = """{"v":${SaveCodec.VERSION},"scene":"ilk_canavar","name":"Eski","history":[{"s":"ogretici_uyanis","c":"ciglige_kos","f":"deniz_arman"},{"s":"giris_yanki","c":"x"}]}"""
        val old = SaveCodec.decode(oldJson).state
        assertEquals(
            listOf(HistoryEntry("ogretici_uyanis", "ciglige_kos", "deniz_arman"), HistoryEntry("giris_yanki", "x")),
            old.history,
        )
        assertTrue(old.history.all { it.shown == null })
        // Eski girdiler de çizilir.
        assertEquals(2, engine.history(engine.sanitize(old), lang).size)
    }

    // ---- 5: perde değişiminde Dikkat eşikleri yeni perde için kurulur ----

    @Test
    fun `perde degisince yarilanan dikkatin ustunde kaldigi esikler yeni perdede gecilmis sayilir`() {
        val base = fresh().copy(day = 30, attention = 100).let { it.copy(daily = it.daily?.copy(completed = true)) }
        assertEquals(1, base.act)
        val r = engine.applyEffects(base, listOf(Effect.AdvanceDays(1)), lang)
        var s = r.state
        assertEquals(2, s.act)
        assertEquals(50, s.attention)
        assertTrue(s.hasFlag(EffectApplier.attentionFlag(25, 2)))
        assertTrue(s.hasFlag(EffectApplier.attentionFlag(50, 2)))
        assertFalse(s.hasFlag(EffectApplier.attentionFlag(75, 2)))
        assertEquals(1, s.seeds.count { it.eventId == "dikkat_50_p2" })
        assertEquals(0, s.seeds.count { it.eventId == "dikkat_75_p2" })

        // Çift tetikleme yok: eşiğin altına sönüp yeniden tırmanınca aynı perdede ikinci tohum gelmez.
        s = apply(s, Effect.ShiftAttention(-30))
        s = apply(s, Effect.ShiftAttention(35))
        assertEquals(55, s.attention)
        assertEquals(1, s.seeds.count { it.eventId == "dikkat_50_p2" })
        // Henüz geçilmemiş eşik normal yoldan bir kez tetiklenir.
        s = apply(s, Effect.ShiftAttention(25))
        assertTrue(s.hasFlag(EffectApplier.attentionFlag(75, 2)))
        assertEquals(1, s.seeds.count { it.eventId == "dikkat_75_p2" })
    }

    @Test
    fun `dusuk dikkatle perde degisince esik tetiklenmez`() {
        val base = fresh().copy(day = 30, attention = 40).let { it.copy(daily = it.daily?.copy(completed = true)) }
        val s = apply(base, Effect.AdvanceDays(1))
        assertEquals(20, s.attention)
        assertTrue(EffectApplier.ATTENTION_THRESHOLDS.none { s.hasFlag(EffectApplier.attentionFlag(it, 2)) })
        assertTrue(s.seeds.none { it.eventId.startsWith("dikkat_") })
    }

    // ---- 6: evrimde yeni gelen ceza yeteneğinin bedeli bir kez ödenir ----

    @Test
    fun `evrimle gelen ceza yeteneginin bedeli ayni evrimde iki kez kesilmez`() {
        // Gerçek içerikte hiçbir evrim sınıfı ceza yeteneği vermiyor: Ruh Tüccarı'nın yeteneği bu test için değiştirilir.
        val evolved = content.classes.getValue("ruh_tuccari").copy(skill = "dehset_maskesi")
        assertEquals("bos_kalp", evolved.evolvesFrom)
        val engine = StoryEngine(content.copy(classes = content.classes + (evolved.id to evolved)))
        val newSkill = content.skills.getValue(evolved.skill!!)
        assertTrue(newSkill.penalty.isNotEmpty())
        val oldSkill = content.skills.getValue("ruh_emme")
        assertTrue(oldSkill.penalty.isNotEmpty())
        var s = fresh().let {
            it.copy(
                player = it.player.copy(level = 24, classId = "bos_kalp", skills = listOf(SkillState("ruh_emme"))),
                firstClaims = mapOf("ilk_evrilen" to "aras_kurt"),
            )
        }
        s = engine.applyEffects(s, listOf(Effect.GainXp(Progression.xpToNext(24))), lang).state
        val evo = s.prompts.first { it.kind == PromptKind.EVOLUTION }
        assertTrue(evolved.id in evo.options)
        s = s.copy(prompts = listOf(evo))
        val before = s.player.stats
        s = engine.resolvePrompt(s, evolved.id, lang).state
        assertEquals(25, s.player.level)
        val mult = Progression.growthMultiplier(Grade.E)
        Stat.entries.forEach { stat ->
            val expected = before[stat] + (evolved.bonus[stat] ?: 0) +
                (newSkill.penalty[stat] ?: 0) + // yeni yetenek: yalnız kazanılırken
                (oldSkill.penalty[stat] ?: 0) + // eski ceza yeteneği: kademede yeniden
                (evolved.growth[stat] ?: 0) * mult
            assertEquals("$stat", expected, s.player.stats[stat])
        }
    }

    // ---- 7: sınıf teklifi kademe evriminden önce; evrim seçenekleri seçilen sınıfa göre ----

    @Test
    fun `tek xp odulu iki kapiyi gecirirse once sinif teklifi gelir ve evrim secenekleri sinifa gore kurulur`() {
        var s = apply(fresh(), Effect.ShiftAffinity(Affinity.STEALTH, 5))
        s = apply(s, Effect.GainXp(xpForLevel(30)))
        assertNull(s.player.classId)
        assertEquals(24, s.player.level)
        val offerAt = s.prompts.indexOfFirst { it.kind == PromptKind.CLASS_OFFER }
        val evoAt = s.prompts.indexOfFirst { it.kind == PromptKind.EVOLUTION }
        assertTrue(offerAt >= 0 && evoAt >= 0)
        assertTrue("sınıf teklifi evrimden önce olmalı", offerAt < evoAt)
        while (s.prompts.first().kind != PromptKind.CLASS_OFFER) s = engine.resolvePrompt(s, s.prompts.first().options.last(), lang).state
        s = engine.resolvePrompt(s, "izsiz", lang).state
        val evo = s.prompts.first { it.kind == PromptKind.EVOLUTION }
        assertEquals(setOf("gece_bicagi", "sis_kacagi"), evo.options.toSet())
        // Görünüm de sınıfın evrimlerini gösterir ve seçim uygulanır.
        while (s.prompts.first().kind != PromptKind.EVOLUTION) s = engine.resolvePrompt(s, s.prompts.first().options.last(), lang).state
        assertEquals(setOf("gece_bicagi", "sis_kacagi"), engine.view(s, lang).prompt!!.options.map { it.id }.toSet())
        s = engine.resolvePrompt(s, "gece_bicagi", lang).state
        assertEquals("gece_bicagi", s.player.classId)
    }

    @Test
    fun `eski kayitta evrimin arkasinda kalmis sinif teklifi one alinir`() {
        var s = apply(fresh(), Effect.ShiftAffinity(Affinity.STEALTH, 5))
        s = apply(s, Effect.GainXp(xpForLevel(30)))
        val offer = s.prompts.first { it.kind == PromptKind.CLASS_OFFER }
        val evo = s.prompts.first { it.kind == PromptKind.EVOLUTION }
        // Düzeltmeden önceki sıra: evrim (yalnız genel) önde.
        s = s.copy(prompts = listOf(evo.copy(options = listOf(EffectApplier.GENERIC_EVOLUTION)), offer))
        s = apply(s, Effect.AddVar("x", 0))
        assertEquals(listOf(PromptKind.CLASS_OFFER, PromptKind.EVOLUTION), s.prompts.map { it.kind })
    }

    // ---- 8: kapı düşman adları ölçeklemeden okunur ----

    @Test
    fun `kapi gorunumu olcekli dusmanin adini temel tanimdan okur`() {
        val s0 = atHub()
        val region = s0.region!!
        val gate = Gate(uid = 99, grade = Grade.E, enemies = listOf("kanal_faresi@40", "kanal_faresi@40", "sis_tazisi"), openedDay = s0.day, deadline = s0.day + 3)
        val s = s0.copy(regions = s0.regions + (region to s0.regions.getValue(region).copy(gates = listOf(gate))))
        val rat = content.enemies.getValue("kanal_faresi").name[lang]
        val hound = content.enemies.getValue("sis_tazisi").name[lang]
        assertEquals(content.enemy("kanal_faresi@40")!!.name[lang], rat)
        val view = engine.map(s, lang).first { it.id == region }.gates.single()
        assertEquals("$rat ×2, $hound", view.enemies)
        assertEquals(3, view.daysLeft)
    }

    // ---- 10: operasyon bilgisi önbelleği girdiler değişince yenilenir ----

    @Test
    fun `operasyon bilgisi onbellegi gun seviye ve hazirlik degisince yenilenir`() {
        val s = atHub().copy(chapterPhase = ChapterPhase.PREP)
        fun check(state: WorldState) {
            val info = engine.world.operationInfo(state, 0)!!
            repeat(2) {
                val op = engine.view(state, lang).hub!!.operations.first()
                assertEquals(info.threatLevel, op.threatLevel)
                assertEquals(info.emphasized, op.emphasized)
                assertEquals(info.warning != null, op.warning != null)
                assertEquals(info.preparations.map { it.second }, op.preparations.map { it.done })
                assertEquals(info.opinions.size, op.opinions.size)
            }
        }
        check(s)
        // Seviye: uyarı kalkar.
        check(s.copy(player = s.player.copy(level = 20)))
        // Gün: vurgu değişir.
        check(s.copy(day = s.day + 1, player = s.player.copy(level = 20)))
        // Hazırlık yapıldı.
        val prep = content.chapters.get(s.chapter)!!.preparations.firstOrNull()
        if (prep != null) check(s.copy(flags = s.flags + prep.flag))
        // Yoldaş listesi değişti.
        check(apply(s, Effect.JoinParty("deniz_arman")))
        check(s)
    }

    // ---- 11: geçmiş ayrı istenebilir ----

    @Test
    fun `gecmis ayri istenir ve gorunum onu atlayabilir`() {
        var s = fresh().copy(sceneId = "ogretici_uyanis")
        s = engine.choose(s, "ciglige_kos", lang).state
        val full = engine.view(s, lang)
        assertTrue(full.history.isNotEmpty())
        val light = engine.view(s, lang, withHistory = false)
        assertTrue(light.history.isEmpty())
        assertEquals(full.history, engine.history(s, lang))
        assertEquals(full.copy(history = emptyList()), light)
        // Gün akışında geçmiş boştur (view ile aynı).
        assertTrue(engine.history(atHub(), lang).isEmpty())
    }
}
