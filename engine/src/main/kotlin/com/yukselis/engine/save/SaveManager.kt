package com.yukselis.engine.save

import com.yukselis.engine.core.GameMode
import com.yukselis.engine.core.WorldState

/** Kayıtların fiziksel olarak nereye yazıldığı; Android'de uygulama depolaması, testlerde bellek. */
interface SaveStorage {
    fun read(name: String): String?
    fun write(name: String, data: String)
    fun delete(name: String)

    /**
     * [from] dosyasını [to] adına taşır (varsa üstüne yazar); [from] yoksa hiçbir şey yapmaz. Dosya depolaması bunu
     * içeriği okumadan tek bir yeniden adlandırmayla yapar (otomatik kaydın ucuz yedeği).
     */
    fun rename(from: String, to: String) {
        val data = read(from) ?: return
        write(to, data)
        delete(from)
    }
}

class InMemorySaveStorage : SaveStorage {
    private val files = mutableMapOf<String, String>()
    override fun read(name: String) = files[name]
    override fun write(name: String, data: String) { files[name] = data }
    override fun delete(name: String) { files.remove(name) }
    override fun rename(from: String, to: String) { files.remove(from)?.let { files[to] = it } }
}

class IronmanSaveException : IllegalStateException("Demir Mod'da elle kayıt yapılamaz")

data class SlotInfo(
    val slot: String,
    val playerName: String,
    val day: Int,
    val level: Int,
    val mode: GameMode,
    val ended: Boolean,
    val savedAtMillis: Long,
)

/**
 * Bir otomatik + üç elle kayıt slotu. Demir Mod'da yalnızca otomatik slot kullanılır.
 */
class SaveManager(
    private val storage: SaveStorage,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /**
     * Diskteki otomatik kayıt yedeğe ([AUTO_PREV]) döndürülmeye değer mi: sağlam ve ölü olmayan bir durum mu.
     * `null` = bilinmiyor (süreç yeni açıldı): ilk otomatik kayıtta dosya bir kez çözülerek öğrenilir. Sonrasında dosyayı
     * yazan da okuyan da bu sınıftır; her kayıtta yeniden çözmek gerekmez.
     */
    @Volatile
    private var autoRotatable: Boolean? = null

    /**
     * Otomatik kayıt. Yazmadan önce sağlam olan önceki otomatik kayıt [AUTO_PREV]'e döndürülür: dosya bir gün
     * bozulursa (Demir Mod'da tek kayıt) oyun kaybolmaz, bir önceki adımdan açılır (QA P1-20). Döndürme bir yeniden
     * adlandırmadır: eski dosya okunmaz ve çözülmez (yalnız sürecin ilk kaydında ve bozuk okumadan sonra doğrulanır).
     * Ölü durum yedeğe alınmaz: yedek her zaman dönülebilecek son canlı adımdır.
     */
    fun autosave(state: WorldState): SlotInfo {
        val rotate = autoRotatable
            ?: (storage.read(AUTO)?.let { runCatching { SaveCodec.decode(it) }.getOrNull() }?.let { !it.state.dead } ?: false)
        // Yedek alınamazsa kayıt yine de yazılır: yedeği kaybetmek, kaydı kaybetmekten iyidir.
        if (rotate) runCatching { storage.rename(AUTO, AUTO_PREV) }
        val at = now()
        // Yazma yarıda kalırsa diskte ne olduğu bilinmez: bir sonraki kayıt yeniden doğrular.
        autoRotatable = null
        storage.write(AUTO, SaveCodec.encode(state, at))
        autoRotatable = !state.dead
        return slotInfo(AUTO, state, at)
    }

    /** Bellekteki durumdan slot özeti (dosyayı yeniden okumadan). */
    fun slotInfo(slot: String, state: WorldState, savedAtMillis: Long): SlotInfo =
        SlotInfo(slot, state.playerName, state.day, state.player.level, state.mode, state.ended, savedAtMillis)

    fun save(slot: String, state: WorldState) {
        require(slot in MANUAL) { "Geçersiz slot: $slot" }
        if (state.mode == GameMode.IRONMAN) throw IronmanSaveException()
        storage.write(slot, SaveCodec.encode(state, now()))
    }

    /** Operasyon başlamadan hemen önceki durum (DECISIONS #141). Demir Mod'da yazılmaz (tek kayıt kuralı). */
    fun saveBeforeOperation(state: WorldState) {
        if (state.mode == GameMode.IRONMAN) return
        storage.write(OPERATION, SaveCodec.encode(state, now()))
    }

    /**
     * Başka bir slot yüklenmeden önce o anki oturumu saklar (UI_REVIEW B3): yanlışlıkla yükleme yapıldığında
     * önceki oturuma geri dönülebilir. Demir Mod'da yazılmaz (tek kayıt kuralı).
     */
    fun savePreviousSession(state: WorldState) {
        if (state.mode == GameMode.IRONMAN) return
        storage.write(PREVIOUS_SESSION, SaveCodec.encode(state, now()))
    }

    /** Savaş başında: Normal modda ölümden sonra dönülecek nokta. Demir Mod'da yazılmaz. */
    fun saveCheckpoint(state: WorldState) {
        if (state.mode == GameMode.IRONMAN) return
        storage.write(WorldState.CHECKPOINT_SLOT, SaveCodec.encode(state, now()))
    }

    /**
     * Yalnızca aynı oyunun (aynı tohum ve ad) kayıt noktası döner; başka oyunun noktası yok sayılır. Kayıt noktası
     * güncel durumdan ileride olamaz (eski bir slot yüklendikten sonra kalan nokta ileri sıçratmasın).
     */
    fun loadCheckpoint(current: WorldState): WorldState? =
        load(WorldState.CHECKPOINT_SLOT)?.takeIf { recoverable(it, current) }

    fun clearCheckpoint() = storage.delete(WorldState.CHECKPOINT_SLOT)

    /**
     * Bir slottan yüklenen durum yeni zaman çizgisidir: önceki oturumdan kalan kayıt noktası ona ait değildir.
     * Yüklenen durum savaşın ortasındaysa kayıt noktası o durumun kendisi olur (ölünce slotun kaydedildiği ana dönülür);
     * değilse eski nokta silinir (yenisi bir sonraki savaşın başında yazılır).
     */
    fun rebaseCheckpoint(loaded: WorldState) {
        if (loaded.combat != null && !loaded.dead && loaded.mode != GameMode.IRONMAN) saveCheckpoint(loaded) else clearCheckpoint()
    }

    /**
     * Normal modda ölümden sonra dönülecek durum: kayıt noktası; yoksa sırasıyla otomatik kayıt, onun yedeği ve
     * operasyon öncesi kayıt. Hepsi aynı oyundan, canlı ve güncel durumdan ileride olmayan bir durum olmalıdır.
     */
    fun loadRecovery(current: WorldState): WorldState? =
        loadCheckpoint(current)
            ?: listOf(AUTO, AUTO_PREV, OPERATION).firstNotNullOfOrNull { name -> decode(name)?.state?.takeIf { recoverable(it, current) } }

    private fun recoverable(candidate: WorldState, current: WorldState): Boolean =
        candidate.seed == current.seed && candidate.playerName == current.playerName && !candidate.dead && candidate.day <= current.day

    /** Bozuk ya da okunamayan kayıt null döner; oyun çökmez. */
    fun load(slot: String): WorldState? = read(slot)?.state

    /** Durum ve kayıt zamanı tek çözümlemede (yüklerken dosyayı ikinci kez okumamak için). */
    fun loadData(slot: String): SaveData? = read(slot)

    fun info(slot: String): SlotInfo? = read(slot)?.let { data -> slotInfo(slot, data.state, data.savedAtMillis) }

    fun allSlots(): List<Pair<String, SlotInfo?>> = buildList {
        add(AUTO to info(AUTO))
        info(PREVIOUS_SESSION)?.let { add(PREVIOUS_SESSION to it) }
        add(OPERATION to info(OPERATION))
        MANUAL.forEach { add(it to info(it)) }
    }

    fun delete(slot: String) {
        storage.delete(slot)
        if (slot == AUTO) {
            storage.delete(AUTO_PREV)
            autoRotatable = false
        }
    }

    private fun decode(name: String): SaveData? = storage.read(name)?.let { runCatching { SaveCodec.decode(it) }.getOrNull() }

    private fun read(slot: String): SaveData? {
        if (slot != AUTO) return decode(slot)
        val primary = decode(AUTO)
        // Okuma, dosyanın sağlam olup olmadığını da öğretir: bozuk otomatik kayıt yedeğin üstüne döndürülmez.
        autoRotatable = primary?.let { !it.state.dead } ?: false
        return primary ?: decode(AUTO_PREV)
    }

    companion object {
        const val AUTO = "auto"
        /** Bir önceki sağlam otomatik kayıt; yalnız otomatik kayıt okunamazsa kullanılır. */
        const val AUTO_PREV = "auto.prev"
        /** Başka bir kayıt yüklenmeden önce saklanan oturum (UI_REVIEW B3). */
        const val PREVIOUS_SESSION = "onceki"
        val MANUAL = listOf("slot1", "slot2", "slot3")

        /** Operasyon öncesi otomatik kayıt. */
        const val OPERATION = "operasyon"
    }
}
