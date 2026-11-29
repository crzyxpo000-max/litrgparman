package com.yukselis.engine.world

import com.yukselis.engine.content.ContentParser
import com.yukselis.engine.core.Rng
import com.yukselis.engine.core.WorldState
import com.yukselis.engine.npc.NpcStatus
import com.yukselis.engine.npc.ThresholdKind
import com.yukselis.engine.story.Content
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.math.abs
import kotlin.math.pow

/**
 * Hikaye Yönetmeni (GDD): uygun olayları filtreler ve puanlar.
 *
 *     Puan = Ağırlık · Gerilim uyumu · Tazelik · Kişisel bağ · Ana yay önceliği
 *
 * Ana yay düğümleri ve vadesi gelen tohumlar puanlanmaz; "zorunlu" olarak her zaman kazanır.
 */
class Director(private val content: Content) {

    /**
     * @param anywhere konum ve bölge denetimi yapılmaz: üste gösterilecek "başka bölgede" görev kartları için
     *   (o kart oynanınca oraya bir yan görev başlar).
     */
    fun eligible(state: WorldState, e: EventDef, anywhere: Boolean = false): Boolean {
        if (e.id in state.dayState.seen && !e.repeatable) return false
        if (e.acts.isNotEmpty() && state.act !in e.acts) return false
        if (!anywhere && e.regions.isNotEmpty() && state.region !in e.regions) return false
        if (!anywhere && !fitsLocation(state, e)) return false
        if (state.day < e.dayMin || state.day > e.dayMax) return false
        if (!npcsAlive(state, e)) return false
        return e.condition?.test(state) ?: true
    }

    /** Üs bölgesi (perdeye göre); bölüm yapısı yoksa başlangıç bölgesi. */
    fun base(state: WorldState): String? =
        content.chapters.base(content.chapters.get(state.chapter)?.act ?: state.act) ?: content.startRegion

    /**
     * Konum kuralı (DECISIONS #130): üste yalnız `us` ve üs bölgesindeki olaylar; keşif görevinde yalnız o bölgenin
     * ve `*` olayları; operasyon ve yan görevde havuzdan hiçbir şey (yalnız görevin kendi olayları).
     */
    fun fitsLocation(state: WorldState, e: EventDef): Boolean = locationRule(state)(e)

    /**
     * Konum kuralının bu durum için çözülmüş hali: üs bir kez hesaplanır, olay başına yeniden değil (bütün havuz
     * taranırken [fitsLocation] yerine bu kullanılır).
     */
    fun locationRule(state: WorldState): (EventDef) -> Boolean {
        if (content.chapters.isEmpty) return { true }
        val m = state.mission
        if (m == null) {
            val home = base(state)
            return { e -> ChapterTable.BASE in e.where || home in e.where }
        }
        if (m.kind != MissionKind.EXPLORE) return { false }
        return { e -> m.region in e.where || ChapterTable.ANYWHERE in e.where }
    }

    /** Olayın oyuncunun gidebileceği ilk bölgesi (üsteki görev kartı için); yoksa null. */
    fun missionRegion(state: WorldState, e: EventDef, reachable: (String) -> Boolean): String? {
        val home = base(state)
        return e.where.firstOrNull { it != ChapterTable.BASE && it != ChapterTable.ANYWHERE && it != home && reachable(it) }
    }

    /** Operasyon ve yan görev kuyruğundaki olay: gün ve yer denetimi yok, koşul ve NPC'ler var. */
    fun eligibleQueued(state: WorldState, e: EventDef): Boolean {
        if (e.id in state.dayState.seen && !e.repeatable) return false
        if (!npcsAlive(state, e)) return false
        return e.condition?.test(state) ?: true
    }

    /** Zorunlu olay: önce vadesi gelmiş ana yay düğümü, sonra vadesi gelmiş ve koşulu tutan tohum. */
    fun forced(state: WorldState): Forced? {
        content.events.values
            .filter { it.mainArcDay != null && state.day >= it.mainArcDay && it.id !in state.dayState.seen }
            .sortedBy { it.mainArcDay }
            .firstOrNull { eligibleIgnoringDay(state, it) }
            ?.let { return Forced(it.id, null) }
        return dueSeed(state)?.let { Forced(it.eventId, it) }
    }

    /** Vadesi gelmiş, koşulu tutan ve buraya uyan ilk tohum (bölüm yapısında konum kuralıyla). */
    fun dueSeed(state: WorldState, here: Boolean = true): Seed? {
        val due = state.seeds.filter { it.dueDay <= state.day }.sortedBy { it.dueDay }
        for (seed in due) {
            val event = content.events[seed.eventId] ?: continue
            if (here && !fitsLocation(state, event)) continue
            if (seedConditionHolds(state, seed) && (event.repeatable || event.id !in state.dayState.seen)) return seed
        }
        return null
    }

    /** Vadesi gelmiş ama başka bir bölgede geçen tohumlar (üste görev kartı olur). */
    fun dueElsewhere(state: WorldState): List<Seed> =
        state.seeds.filter { seed ->
            val event = content.events[seed.eventId] ?: return@filter false
            seed.dueDay <= state.day && !fitsLocation(state, event) && seedConditionHolds(state, seed) &&
                (event.repeatable || event.id !in state.dayState.seen) && npcsAlive(state, event)
        }.sortedBy { it.dueDay }

    /** Vadesi geçmiş ama koşulu artık tutmayan tohumlar kurur (atılır). */
    fun witheredSeeds(state: WorldState): List<Seed> =
        state.seeds.filter { seed ->
            val event = content.events[seed.eventId]
            // Bölümün yönettiği olay (brifing/operasyon/darboğaz) tohumla gelmez: yeri bölüm tablosu (DECISIONS #134).
            // Ana yay düğümü de tohumla erken gelmez: bölüm kuralıyla gelir.
            seed.eventId in content.chapters.managed || (!content.chapters.isEmpty && event?.mainArcDay != null) ||
            seed.dueDay <= state.day && (
                event == null || !seedConditionHolds(state, seed) || (!event.repeatable && event.id in state.dayState.seen) ||
                    !npcsAlive(state, event) || (seed.npc != null && state.npcs[seed.npc]?.alive == false) ||
                    staleThreshold(state, seed)
                )
        }

    /**
     * Eşik tohumu artık anlamsız mı: NPC şehirden gittiyse (GONE) hiçbir eşik sahnesi oynanmaz; yanında yürüyen birini
     * anlatan eşikler (kişisel görev, kaçış, itaat, ayrılık) NPC artık yoldaş değilse de düşer.
     */
    private fun staleThreshold(state: WorldState, seed: Seed): Boolean {
        val id = seed.npc ?: return false
        val kind = thresholdKindOf(seed.eventId, id) ?: return false
        val npc = state.npcs[id] ?: return false
        if (npc.status == NpcStatus.GONE) return true
        return kind in COMPANION_THRESHOLDS && !npc.companion
    }

    /** Tohumun olayı bu NPC'nin bir eşik olayıysa (`esik_<tur>` ya da `esik_<tur>_<npc>`) türü; değilse null. */
    fun thresholdKindOf(eventId: String, npc: String): ThresholdKind? =
        ThresholdKind.entries.firstOrNull { eventId == it.genericEvent || eventId == "${it.genericEvent}_$npc" }

    data class Forced(val eventId: String, val seed: Seed?)

    /** Ölen NPC'nin yay düğümleri kapanır: olayın NPC'lerinden biri ölüyse olay gelmez (ölüm kalıcıdır). */
    /**
     * Saha kampı sahnesi (DECISIONS #144, #146): keşif görevindeyken bu bölgeye etiketli, koşulu tutan ve bütün NPC'leri
     * o gece kampa gelebilen kamp olayları.
     */
    fun campScenes(state: WorldState): List<EventDef> {
        val m = state.mission ?: return emptyList()
        if (m.kind != MissionKind.EXPLORE) return emptyList()
        return content.events.values.filter { e ->
            e.camp && m.region in e.where && e.npcs.isNotEmpty() && e.npcs.all { canJoinCamp(state, it) } && eligible(state, e)
        }.sortedBy { it.id }
    }

    /**
     * Kampa kim gelebilir (DECISIONS #146): yoldaş her zaman; yoldaş olmayan bir müttefik de tanışılmışsa, yaşıyorsa,
     * şehirden gitmemişse, hain işareti yoksa ve güveni en az [CAMP_TRUST_MIN] ise o gece kampa uğrar.
     */
    fun canJoinCamp(state: WorldState, id: String): Boolean {
        val n = state.npcs[id] ?: return false
        if (n.status != com.yukselis.engine.npc.NpcStatus.ACTIVE) return false
        if (n.companion) return true
        return n.known && CAMP_BETRAYER_MARK !in n.marks && n.relation.trust >= CAMP_TRUST_MIN
    }

    fun npcsAlive(state: WorldState, e: EventDef): Boolean = e.npcs.all { state.npcs[it]?.alive != false }

    private fun eligibleIgnoringDay(state: WorldState, e: EventDef): Boolean {
        if (e.acts.isNotEmpty() && state.act !in e.acts) return false
        if (e.regions.isNotEmpty() && state.region !in e.regions) return false
        if (!npcsAlive(state, e)) return false
        return e.condition?.test(state) ?: true
    }

    /** Tohum koşulları kayıtta metin olarak durur; her gün yeniden ayrıştırılmasın diye önbellek (QA P2-8). */
    private val seedConditions = java.util.concurrent.ConcurrentHashMap<String, Result<com.yukselis.engine.story.Condition>>()

    /**
     * Koşul metni `JsonObject.toString()` çıktısıdır (içerik ayrıştırıcısı ve NPC motoru öyle yazar): JSON olarak okunur,
     * çalışma zamanında YAML ayrıştırıcısı yüklenmez. Okunamayan koşul tutmamış sayılır.
     */
    fun seedConditionHolds(state: WorldState, seed: Seed): Boolean {
        val raw = seed.condition ?: return true
        val focused = state.copy(focusNpc = seed.npc ?: state.focusNpc)
        val cond = seedConditions.getOrPut(raw) { runCatching { ContentParser.condition(SEED_JSON.parseToJsonElement(raw).jsonObject, content.endings) } }
        return cond.getOrNull()?.let { runCatching { it.test(focused) }.getOrDefault(false) } ?: false
    }

    /** Hedef gerilim eğrisi: yükselen → zirve → nefes. Dikkat yükseldikçe eğri yukarı kayar. */
    fun desiredTension(state: WorldState): Int {
        val recent = state.dayState.recentTension
        // GDD: üç ağır olaydan sonra kamp ateşi (QA P1-12; önceden iki).
        if (recent.size >= HEAVY_RUN && recent.takeLast(HEAVY_RUN).all { it >= 3 }) return 1
        val last = recent.lastOrNull() ?: 1
        // Dikkat eğriyi en çok bir basamak yukarı kaydırır; yoksa yüksek Dikkat'te hedef hep 4'e kilitleniyordu.
        return (last + 1 + minOf(state.attention / ATTENTION_STEP, 1)).coerceIn(1, 4)
    }

    fun tensionFit(state: WorldState, e: EventDef): Double = 1.0 / (1 + abs(desiredTension(state) - e.tension))

    /** Tazelik: yakında görülen etiketler cezalandırılır (her çakışma ×0,6). */
    fun freshness(state: WorldState, e: EventDef): Double {
        val recent = state.dayState.recentTags
        val overlaps = e.tags.sumOf { tag -> recent.count { it == tag } }
        return 0.6.pow(overlaps)
    }

    /** Kişisel bağ: olaydaki NPC'lerle ilişki yüksekse öne çıkar (Aşama 5'e kadar `iliski_<npc>` değişkeni). */
    fun bond(state: WorldState, e: EventDef): Double {
        if (e.npcs.isEmpty()) return 1.0
        val best = e.npcs.maxOf { npc -> bondValue(state, npc) }
        return 1.0 + best.coerceAtLeast(0) / 100.0
    }

    /** Kişisel bağ değeri: NPC'ye güven ve bağlılığın ortalaması (Aşama 5). */
    fun bondValue(state: WorldState, npc: String): Int = state.npcs[npc]?.relation?.let { (it.trust + it.bond) / 2 } ?: 0

    fun score(state: WorldState, e: EventDef): Double =
        // GDD'deki Öncelik_anayay çarpanı burada yok: ana yay düğümleri puanlanmaz, `forced` ile her zaman kazanır
        // (eski arcPriority çarpanı adaylarda hep 1,0'dı; QA P2-7).
        e.weight * tensionFit(state, e) * freshness(state, e) * bond(state, e)

    /**
     * Havuza girebilen olaylar (tohum/eşik, kamp, ana yay ve bölümün yönettiği olaylar hariç), kimliğe göre sıralı.
     * İçerik değişmez olduğundan bir kez kurulur; her üs girişinde 500'ü aşkın olay yeniden süzülüp sıralanmaz.
     */
    private val pool: List<EventDef> by lazy {
        content.events.values
            .filter { !it.seedOnly && !it.camp && it.mainArcDay == null && it.id !in content.chapters.managed }
            .sortedBy { it.id }
    }

    /** Perdeye göre havuz dilimi (perdesiz olaylar her dilimde); sıra [pool] ile aynıdır. */
    private val poolByAct = java.util.concurrent.ConcurrentHashMap<Int, List<EventDef>>()

    private fun poolFor(act: Int): List<EventDef> = poolByAct.getOrPut(act) { pool.filter { it.acts.isEmpty() || act in it.acts } }

    /** Havuzdan seçilebilir olaylar (tohum/eşik olayları ve zorunlular hariç), puanlarıyla. */
    fun candidates(state: WorldState, anywhere: Boolean = false): List<Pair<EventDef, Double>> {
        // Önce ucuz yer denetimi, sonra gün/NPC/koşul (koşul sınaması en pahalı adım).
        val placed = if (anywhere) poolFor(state.act) else poolFor(state.act).filter(hereRule(state))
        return placed.filter { eligible(state, it, anywhere = true) }.map { it to score(state, it) }
    }

    /**
     * Her yerdeki adaylardan ([candidates] `anywhere = true`) buraya uyanlar: `candidates(state)` ile aynı liste, havuzu
     * ikinci kez taramadan (üsteki el: buradaki kartlar + başka bölgelerin görev kartları tek taramadan çıkar).
     */
    fun here(state: WorldState, all: List<Pair<EventDef, Double>>): List<Pair<EventDef, Double>> {
        val rule = hereRule(state)
        return all.filter { rule(it.first) }
    }

    private fun hereRule(state: WorldState): (EventDef) -> Boolean {
        val fits = locationRule(state)
        return { e -> (e.regions.isEmpty() || state.region in e.regions) && fits(e) }
    }

    /** Fırsat eli: puanla ağırlıklı, yerine koymasız n kart. */
    fun deal(
        state: WorldState,
        rng: Rng,
        n: Int = HAND_SIZE,
        tag: String? = null,
        anywhere: Boolean = false,
        filter: (EventDef) -> Boolean = { true },
    ): List<String> =
        dealFrom(candidates(state, anywhere).filter { (tag == null || tag in it.first.tags) && filter(it.first) }, rng, n)

    /** Hazır aday listesinden el dağıtır ([deal] ile aynı çekiliş; zar tüketimi de aynı). */
    fun dealFrom(candidates: List<Pair<EventDef, Double>>, rng: Rng, n: Int): List<String> {
        val pool = candidates.toMutableList()
        val hand = mutableListOf<String>()
        while (hand.size < n && pool.isNotEmpty()) {
            val total = pool.sumOf { it.second }
            var r = rng.nextDouble() * total
            val pick = pool.firstOrNull { r -= it.second; r <= 0 } ?: pool.last()
            hand += pick.first.id
            pool.remove(pick)
        }
        return hand
    }

    companion object {
        /** Tohum koşulu okuyucusu: eski kayıtlardaki elle yazılmış (tırnaksız) koşullar da okunsun diye hoşgörülü. */
        private val SEED_JSON = Json { isLenient = true }

        /** Yalnız yoldaşken anlamlı eşikler (`NpcEngine.thresholds` bunları yalnız yoldaşa eker). */
        val COMPANION_THRESHOLDS = setOf(ThresholdKind.PERSONAL, ThresholdKind.FLEE, ThresholdKind.OBEY, ThresholdKind.DEPARTURE)

        const val HAND_SIZE = 3

        /** Perde 1'de el 2 kart (Paket 3, DECISIONS #163): Öğretici günleri 27 olayla tıka basa doluydu. */
        const val HAND_SIZE_ACT1 = 2

        fun handSize(state: WorldState): Int = if (state.act <= 1) HAND_SIZE_ACT1 else HAND_SIZE

        /** Yoldaş olmayan bir müttefikin kampa gelmesi için en az güven (DECISIONS #146). */
        const val CAMP_TRUST_MIN = 10
        const val CAMP_BETRAYER_MARK = "hain"
        const val ATTENTION_STEP = 40
        const val HEAVY_RUN = 3
        const val RECENT_TENSION = 6
        const val RECENT_TAGS = 12
    }
}
