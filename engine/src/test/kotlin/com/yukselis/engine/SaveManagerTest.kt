package com.yukselis.engine

import com.yukselis.engine.content.ContentLoader
import com.yukselis.engine.content.DirectoryContentSource
import com.yukselis.engine.core.GameMode
import com.yukselis.engine.core.WorldState
import com.yukselis.engine.i18n.Lang
import com.yukselis.engine.save.InMemorySaveStorage
import com.yukselis.engine.save.SaveCodec
import com.yukselis.engine.save.SaveManager
import com.yukselis.engine.save.SaveStorage
import com.yukselis.engine.story.StoryEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Okuma/yazma/taşıma sayılarını tutan depolama: otomatik kaydın ucuz kaldığını sınar. */
private class CountingStorage(private val inner: SaveStorage = InMemorySaveStorage()) : SaveStorage {
    var reads = 0
    var writes = 0
    var renames = 0
    override fun read(name: String): String? { reads++; return inner.read(name) }
    override fun write(name: String, data: String) { writes++; inner.write(name, data) }
    override fun delete(name: String) = inner.delete(name)
    override fun rename(from: String, to: String) { renames++; inner.rename(from, to) }
}

/** Otomatik kaydın yedeği, kayıt noktasının zaman çizgisi ve ölümden dönüş (inceleme düzeltmeleri). */
class SaveManagerTest {
    private val engine = StoryEngine(ContentLoader.load(DirectoryContentSource(File("../content"))))

    private fun fresh(seed: Long = 5, mode: GameMode = GameMode.NORMAL) = engine.newGame("Ece", mode, seed = seed)

    /** Açılış savaşının ilk anı. */
    private fun inCombat(seed: Long = 77): WorldState {
        var s = engine.newGame("Ece", GameMode.NORMAL, seed = seed)
        s = transfer(engine, s, "el_tut")
        s = engine.choose(s, "ciglige_kos", Lang.TR).state
        s = engine.choose(s, "dovus", Lang.TR).state
        assertNotNull(s.combat)
        return s
    }

    @Test
    fun otomatikKayitEskiDosyayiCozmedenYedekler() {
        val storage = CountingStorage()
        val saves = SaveManager(storage) { 7L }
        val s = fresh()
        saves.autosave(s)
        val readsAfterFirst = storage.reads
        repeat(5) { saves.autosave(s.copy(day = it + 1)) }
        // İlk kayıttan sonra dosya okunmaz: her kayıt bir taşıma + bir yazma.
        assertEquals(readsAfterFirst, storage.reads)
        assertEquals(5, storage.renames)
        assertEquals(6, storage.writes)
        assertEquals(5, saves.load(SaveManager.AUTO)?.day)
        assertEquals(4, SaveCodec.decode(storage.read(SaveManager.AUTO_PREV)!!).state.day)
    }

    @Test
    fun otomatikKayitOzetiBellektenDoner() {
        val saves = SaveManager(InMemorySaveStorage()) { 99L }
        val s = fresh().copy(day = 12)
        val info = saves.autosave(s)
        assertEquals(saves.info(SaveManager.AUTO), info)
        assertEquals(99L, info.savedAtMillis)
        assertEquals(12, info.day)
        assertEquals(99L, saves.loadData(SaveManager.AUTO)?.savedAtMillis)
    }

    @Test
    fun surecinIlkKaydiDisktekiDosyayiDogrular() {
        // Yeni süreç (yeni SaveManager): diskteki bozuk otomatik kayıt yedeğin üstüne döndürülmez.
        val storage = InMemorySaveStorage()
        val s = fresh()
        SaveManager(storage).apply { autosave(s); autosave(s.copy(day = 3)) }
        storage.write(SaveManager.AUTO, "{bozuk")
        val next = SaveManager(storage)
        next.autosave(s.copy(day = 4))
        assertEquals(0, SaveCodec.decode(storage.read(SaveManager.AUTO_PREV)!!).state.day)
        // Sağlam dosya ise döndürülür.
        next.autosave(s.copy(day = 5))
        assertEquals(4, SaveCodec.decode(storage.read(SaveManager.AUTO_PREV)!!).state.day)
    }

    @Test
    fun yazmaYaridaKalirsaYedekDurur() {
        // Taşıma yapıldı, yazma olmadı (süreç öldü): otomatik kayıt yedekten açılır.
        val storage = InMemorySaveStorage()
        val saves = SaveManager(storage)
        saves.autosave(fresh().copy(day = 8))
        storage.rename(SaveManager.AUTO, SaveManager.AUTO_PREV)
        assertEquals(8, SaveManager(storage).load(SaveManager.AUTO)?.day)
    }

    @Test
    fun oluDurumYedegeAlinmaz() {
        val storage = InMemorySaveStorage()
        val saves = SaveManager(storage)
        val s = inCombat()
        saves.autosave(s)
        saves.autosave(s.copy(dead = true))
        // Arka plana alınınca aynı ölü durum bir kez daha yazılır: yedek canlı adım olarak kalmalı.
        saves.autosave(s.copy(dead = true))
        saves.autosave(s.copy(dead = true))
        assertTrue(saves.load(SaveManager.AUTO)!!.dead)
        assertEquals(false, SaveCodec.decode(storage.read(SaveManager.AUTO_PREV)!!).state.dead)
        // Yeni süreçte de aynı.
        SaveManager(storage).autosave(s.copy(dead = true))
        assertEquals(false, SaveCodec.decode(storage.read(SaveManager.AUTO_PREV)!!).state.dead)
    }

    @Test
    fun kayitNoktasiIleriSicratmaz() {
        // Slot 10. günde kaydedildi, oyun 40. güne ilerledi (kayıt noktası 40. gün), slot yüklendi ve ölündü.
        val saves = SaveManager(InMemorySaveStorage())
        val day10 = inCombat().copy(day = 10)
        saves.saveCheckpoint(day10.copy(day = 40, combat = null))
        assertNull(saves.loadCheckpoint(day10.copy(dead = true)))
        // Yükleme kayıt noktasını yüklenen zaman çizgisine taşır.
        saves.rebaseCheckpoint(day10)
        val back = saves.loadCheckpoint(day10.copy(dead = true))
        assertEquals(10, back?.day)
        assertNotNull(back?.combat)
        assertEquals(false, back?.dead)
    }

    @Test
    fun savasDisiYuklemeEskiKayitNoktasiniSiler() {
        val saves = SaveManager(InMemorySaveStorage())
        val s = fresh()
        saves.saveCheckpoint(s.copy(day = 3))
        saves.rebaseCheckpoint(s.copy(day = 20))
        assertNull(saves.load(WorldState.CHECKPOINT_SLOT))
        // Demir Mod'da kayıt noktası yazılmaz.
        saves.rebaseCheckpoint(inCombat().copy(mode = GameMode.IRONMAN))
        assertNull(saves.load(WorldState.CHECKPOINT_SLOT))
    }

    @Test
    fun olumdenDonusSirasi() {
        val storage = InMemorySaveStorage()
        val saves = SaveManager(storage)
        val alive = inCombat().copy(day = 6)
        val dead = alive.copy(dead = true)
        // Hiçbir şey yok: dönüş yok.
        assertNull(saves.loadRecovery(dead))
        // Yalnız operasyon öncesi kayıt.
        saves.saveBeforeOperation(alive.copy(day = 2, combat = null))
        assertEquals(2, saves.loadRecovery(dead)?.day)
        // Otomatik kayıt ölü, yedeği canlı: yedek döner.
        saves.autosave(alive.copy(day = 5))
        saves.autosave(dead)
        assertEquals(5, saves.loadRecovery(dead)?.day)
        // Kayıt noktası her şeyden önce gelir.
        saves.saveCheckpoint(alive.copy(day = 6, combat = null))
        assertEquals(6, saves.loadRecovery(dead)?.day)
        assertNull(saves.loadRecovery(dead)?.combat)
        // Başka oyunun kayıtları sayılmaz.
        assertNull(saves.loadRecovery(dead.copy(seed = dead.seed + 1)))
    }
}
