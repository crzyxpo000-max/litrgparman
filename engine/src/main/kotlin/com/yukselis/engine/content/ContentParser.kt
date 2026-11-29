package com.yukselis.engine.content

import com.yukselis.engine.combat.AwakeningDef
import com.yukselis.engine.combat.Behavior
import com.yukselis.engine.combat.BossPhase
import com.yukselis.engine.combat.CombatSpec
import com.yukselis.engine.combat.EnemyAttack
import com.yukselis.engine.combat.EnemyDef
import com.yukselis.engine.core.MoralAxis
import com.yukselis.engine.world.ChapterDef
import com.yukselis.engine.world.ChapterTable
import com.yukselis.engine.world.ChoiceKind
import com.yukselis.engine.world.OperationDef
import com.yukselis.engine.world.DiceCheck
import com.yukselis.engine.world.EventDef
import com.yukselis.engine.world.FactionDef
import com.yukselis.engine.world.FeatDef
import com.yukselis.engine.world.QuestDef
import com.yukselis.engine.world.QuestStatus
import com.yukselis.engine.world.RegionDef
import com.yukselis.engine.world.TowerBand
import com.yukselis.engine.world.TowerDef
import com.yukselis.engine.i18n.LText
import com.yukselis.engine.i18n.NameEntry
import com.yukselis.engine.i18n.NameRegistry
import com.yukselis.engine.story.ArchetypeDef
import com.yukselis.engine.story.ChoiceDef
import com.yukselis.engine.story.EndingDef
import com.yukselis.engine.story.EndingTable
import com.yukselis.engine.story.EpilogueLine
import com.yukselis.engine.story.Condition
import com.yukselis.engine.story.Content
import com.yukselis.engine.story.Effect
import com.yukselis.engine.story.Insight
import com.yukselis.engine.story.Notice
import com.yukselis.engine.story.NoticeKind
import com.yukselis.engine.story.Paragraph
import com.yukselis.engine.story.Scene
import com.yukselis.engine.story.SceneNotice
import com.yukselis.engine.story.SystemTexts
import com.yukselis.engine.story.TitleDef
import com.yukselis.engine.system.Affinity
import com.yukselis.engine.system.ClassDef
import com.yukselis.engine.system.ClassKind
import com.yukselis.engine.system.DailyTemplate
import com.yukselis.engine.system.EssenceDef
import com.yukselis.engine.system.FusionRecipe
import com.yukselis.engine.system.Grade
import com.yukselis.engine.system.ItemDef
import com.yukselis.engine.system.ItemType
import com.yukselis.engine.system.ItemUse
import com.yukselis.engine.system.PathDef
import com.yukselis.engine.system.ProfessionDef
import com.yukselis.engine.system.Rarity
import com.yukselis.engine.system.RecipeDef
import com.yukselis.engine.system.SkillDef
import com.yukselis.engine.system.SkillTarget
import com.yukselis.engine.system.SkillType
import com.yukselis.engine.system.Stat
import com.yukselis.engine.system.Stats
import com.yukselis.engine.system.StatusApplication
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

open class ContentFormatException(message: String) : RuntimeException(message)

/**
 * Yeri henüz bilinmeyen biçim hatası (eşlem yerine metin, okunamayan sayı, bilinmeyen koşul…). Ayrıştırıcı içinde en
 * yakın sahne/olay/tanım sarmalayıcısı bunu yer bilgisiyle düz [ContentFormatException]'a çevirir.
 */
internal class ShapeException(message: String) : ContentFormatException(message)

/**
 * content/ altındaki YAML dosyalarını okur. Anahtarlar Türkçe ASCII'dir (GDD: Teknik mimari).
 * Hatalı içerik açık bir mesajla reddedilir; sessizce yutulmaz.
 */
object ContentParser {
    const val SYSTEM = "system.yaml"
    const val CLASSES = "classes.yaml"
    const val SKILLS = "skills.yaml"
    const val ITEMS = "items.yaml"
    const val PROFESSIONS = "professions.yaml"
    const val ESSENCES = "essences.yaml"
    const val DAILY = "daily.yaml"
    const val ENEMIES = "enemies.yaml"
    const val AWAKENINGS = "awakenings.yaml"
    const val REGIONS = "regions.yaml"
    const val FACTIONS = "factions.yaml"
    const val FEATS = "feats.yaml"
    const val QUESTS = "quests.yaml"
    const val FLAGS = "flags.yaml"
    const val TRAITS = "traits.yaml"
    const val KNOWLEDGE = "knowledge.yaml"
    const val ARMY = "army.yaml"
    const val RANKING = "ranking.yaml"
    const val ENDINGS = "endings.yaml"
    const val TOWER = "tower.yaml"
    const val CHAPTERS = "chapters.yaml"

    data class StoryFile(val start: String?, val scenes: List<Scene>)

    /**
     * Sırayı koruyan paralel dönüşüm; hata, ayrıştırıcının kendi istisnasıyla çıkar.
     * Tek bir ortak havuz kullanılır (yük başına üç çağrı için üç kez iş parçacığı kurup yıkmak yerine). İş parçacıkları
     * arka plan (daemon) türündedir ve boşta kalınca kendiliğinden kapanır: Android'de (önbellekten yükleme de buradan
     * geçer) ve Gradle JVM'inde geride iş parçacığı bırakmaz, kapatma çağrısı gerekmez.
     */
    internal fun <T, R> parallelMap(items: List<T>, f: (T) -> R): List<R> {
        // Havuz iş parçacığından gelen iç içe çağrı kuyruğu kilitlemesin: sırayla çalışır.
        if (items.size < 2 || PARSE_THREADS < 2 || Thread.currentThread().name.startsWith(PARSE_THREAD_PREFIX)) return items.map(f)
        val futures = items.map { item -> parsePool.submit(java.util.concurrent.Callable { f(item) }) }
        return futures.map { fut ->
            try {
                fut.get()
            } catch (e: java.util.concurrent.ExecutionException) {
                throw e.cause ?: e
            }
        }
    }

    private const val MAX_PARSE_THREADS = 4
    private const val PARSE_THREAD_PREFIX = "content-parse-"
    private const val PARSE_IDLE_SECONDS = 5L
    private val PARSE_THREADS = Runtime.getRuntime().availableProcessors().coerceIn(1, MAX_PARSE_THREADS)

    private val parsePool: java.util.concurrent.ExecutorService by lazy {
        val counter = java.util.concurrent.atomic.AtomicInteger()
        java.util.concurrent.ThreadPoolExecutor(
            PARSE_THREADS, PARSE_THREADS, PARSE_IDLE_SECONDS, java.util.concurrent.TimeUnit.SECONDS,
            java.util.concurrent.LinkedBlockingQueue(),
        ) { r -> Thread(r, PARSE_THREAD_PREFIX + counter.incrementAndGet()).apply { isDaemon = true } }
            .apply { allowCoreThreadTimeOut(true) }
    }

    /** Önceden ayrıştırılmış [JsonObject] ağaçlarından (YAML ya da [ContentCache]) [Content] kurar. */
    fun loadTrees(bundle: ContentBundle): Content {
        // Sonlar tablosu olaylardan önce kurulur: `son_uygun` koşulları ona bağlanır, tablo sonra doldurulur.
        val endingTable = EndingTable()
        EndingTable.current = endingTable
        // Dosya adı biliniyorsa (YAML'dan yükleme) biçim hatasının başına yazılır.
        fun <R> perFile(trees: List<JsonObject>, names: List<String>, f: (JsonObject) -> R): List<R> =
            parallelMap(trees.indices.toList()) { i -> inFile(names.getOrNull(i)) { at("kök") { f(trees[i]) } } }
        val stories = perFile(bundle.stories, bundle.storyNames) { parseStory(it) }
        val eventPacks = perFile(bundle.events, bundle.eventNames) { parseEvents(it) }
        val scenes = stories.flatMap { it.scenes } + eventPacks.flatMap { it.second }
        val duplicates = scenes.groupBy { it.id }.filterValues { it.size > 1 }.keys
        if (duplicates.isNotEmpty()) throw ContentFormatException("Aynı kimliğe sahip sahneler: $duplicates")
        val start = stories.mapNotNull { it.start }.distinct().singleOrNull()
            ?: throw ContentFormatException("Tam olarak bir 'baslangic' sahnesi tanımlanmalı")
        fun obj(name: String): JsonObject? = bundle.files[name]

        /** Bir sistem dosyasının tamamı: hata dosya adıyla çıkar. */
        fun <R> file(name: String, f: (JsonObject) -> R): R? = obj(name)?.let { root -> inFile(name) { at("kök") { f(root) } } }

        /** `dosya.yaml` içindeki `anahtar: { kimlik: {…} }` tanımları; hata dosya adı ve kimlikle çıkar. */
        fun <R> defs(name: String, key: String, f: (String, JsonObject) -> R): List<R>? = obj(name)?.let { root ->
            inFile(name) { at(key) { root.objectOf(key).map { (id, v) -> at("$key.$id") { f(id, v.jsonObject) } } } }
        }

        val names = NameRegistry(inFile(ContentLoader.NAMES) { at("kök") { parseNames(bundle.names) } })
        val texts = SystemTexts(file(SYSTEM) { root -> root.map { (k, v) -> k to ltext(v, "system.$k") }.toMap() } ?: emptyMap())
        val npcs = perFile(bundle.npcs, bundle.npcNames) { parseNpc(it) }.also { list ->
            val dup = list.groupBy { it.id }.filterValues { it.size > 1 }.keys
            if (dup.isNotEmpty()) throw ContentFormatException("Aynı kimliğe sahip NPC'ler: $dup")
        }.associateBy { it.id }
        // Her NPC'nin kişisel görevi (Bağlılık ≥ 70 eşiği) Günlük'te görünür.
        val personalQuests = npcs.values.associate { d ->
            val short = names.find(NameEntry.Kind.NPC, d.id)?.short ?: LText(d.id, d.id)
            val goal = d.goals.maxByOrNull { it.priority }?.name ?: LText.EMPTY
            val qid = com.yukselis.engine.npc.NpcEngine.PERSONAL_QUEST_PREFIX + d.id
            qid to QuestDef(qid, texts.formatL("kisisel_gorev_ad", "npc" to short), goal)
        }
        file(ENDINGS) { fillEndings(endingTable, it) }
        return Content(
            endings = endingTable,
            tower = file(TOWER) { it.child("kule")?.let(::parseTower) },
            chapters = file(CHAPTERS, ::parseChapters) ?: ChapterTable(),
            paths = defs(ESSENCES, "yollar") { id, o ->
                PathDef(id, ltext(o["ad"], "$id.ad"), ltext(o["aciklama"], "$id.aciklama"), o.strings("ozler"))
            }?.associateBy { it.id } ?: emptyMap(),
            scenes = scenes.associateBy { it.id },
            names = names,
            titles = inFile(ContentLoader.TITLES) { at("kök") { parseTitles(bundle.titles) } }.associateBy { it.id },
            startScene = start,
            classes = defs(CLASSES, "siniflar", ::parseClass)?.associateBy { it.id } ?: emptyMap(),
            skills = defs(SKILLS, "yetenekler", ::parseSkill)?.associateBy { it.id } ?: emptyMap(),
            fusions = file(SKILLS) { root -> at("kaynastirma") { root.array("kaynastirma").map { parseFusion(it.jsonObject) } } } ?: emptyList(),
            items = defs(ITEMS, "esyalar", ::parseItem)?.associateBy { it.id } ?: emptyMap(),
            professions = defs(PROFESSIONS, "meslekler") { id, o ->
                ProfessionDef(id, ltext(o["ad"], "$id.ad"), ltext(o["aciklama"], "$id.aciklama"))
            }?.associateBy { it.id } ?: emptyMap(),
            recipes = defs(PROFESSIONS, "tarifler", ::parseRecipe)?.associateBy { it.id } ?: emptyMap(),
            essences = defs(ESSENCES, "ozler") { id, o ->
                EssenceDef(id, ltext(o["ad"], "$id.ad"), ltext(o["aciklama"], "$id.aciklama"))
            }?.associateBy { it.id } ?: emptyMap(),
            dailyTemplates = defs(DAILY, "gunluk", ::parseDaily)?.associateBy { it.id } ?: emptyMap(),
            enemies = defs(ENEMIES, "dusmanlar", ::parseEnemy)?.associateBy { it.id } ?: emptyMap(),
            awakenings = defs(AWAKENINGS, "uyanislar", ::parseAwakening) ?: emptyList(),
            events = eventPacks.flatMap { it.first }.also { list ->
                val dup = list.groupBy { it.id }.filterValues { it.size > 1 }.keys
                if (dup.isNotEmpty()) throw ContentFormatException("Aynı kimliğe sahip olaylar: $dup")
            }.associateBy { it.id },
            regions = defs(REGIONS, "bolgeler", ::parseRegion)?.associateBy { it.id } ?: emptyMap(),
            startRegion = file(REGIONS) { it.string("baslangic") },
            factions = defs(FACTIONS, "fraksiyonlar") { id, o ->
                FactionDef(id, o.child("iliski")?.map { (k, x) -> k to x.int("$id.iliski.$k") }?.toMap() ?: emptyMap())
            }?.associateBy { it.id } ?: emptyMap(),
            feats = defs(FEATS, "basarilar", ::parseFeat)?.associateBy { it.id } ?: emptyMap(),
            quests = personalQuests + (defs(QUESTS, "gorevler") { id, o ->
                QuestDef(id, ltext(o["ad"], "$id.ad"), ltext(o["aciklama"], "$id.aciklama"))
            }?.associateBy { it.id } ?: emptyMap()),
            factionValues = defs(FACTIONS, "fraksiyonlar") { id, o -> o.child("degerler")?.let { id to morality(it) } }
                ?.filterNotNull()?.toMap() ?: emptyMap(),
            npcs = npcs,
            traits = defs(TRAITS, "izler", ::parseTrait)?.associateBy { it.id } ?: emptyMap(),
            knowledge = defs(KNOWLEDGE, "bilgiler") { id, o ->
                com.yukselis.engine.npc.KnowledgeDef(id, ltext(o["ad"], "$id.ad"), ltext(o["aciklama"], "$id.aciklama"), o.string("tur") ?: "soylenti")
            }?.associateBy { it.id } ?: emptyMap(),
            army = defs(ARMY, "birlikler") { id, o ->
                com.yukselis.engine.npc.ArmyUnitDef(id, ltext(o["ad"], "$id.ad"), ltext(o["aciklama"], "$id.aciklama"), o.strings("egilim").map { affinity(it, "$id.egilim") }, o.int("guc") ?: 1)
            }?.associateBy { it.id } ?: emptyMap(),
            ranking = file(RANKING, ::parseRanking) ?: com.yukselis.engine.npc.RankingDef(),
            flags = file(FLAGS) { root ->
                at("bayraklar") { root.objectOf("bayraklar").map { (id, v) -> id to (v.jsonPrimitive.contentOrNull ?: "") }.toMap() }
            } ?: emptyMap(),
            texts = texts,
        )
    }

    // ---------------------------------------------------------------- Aşama 5: NPC'ler

    private fun morality(o: JsonObject) = com.yukselis.engine.core.Morality(
        mercy = o.int("merhamet") ?: 0,
        order = o.int("duzen") ?: 0,
        humanity = o.int("insanlik") ?: 0,
    )

    private fun relDeltas(o: JsonObject, where: String): Map<com.yukselis.engine.npc.RelAxis, Int> =
        o.map { (k, v) ->
            (com.yukselis.engine.npc.RelAxis.fromKey(k) ?: throw ShapeException("$where: bilinmeyen ilişki ekseni '$k' (guven/saygi/korku/baglilik)")) to v.int("$where.$k")
        }.toMap()

    private fun ltexts(e: JsonElement?, where: String): List<LText> = when (e) {
        null -> emptyList()
        is JsonArray -> e.map { ltext(it, where) }
        else -> listOf(ltext(e, where))
    }

    fun parseNpc(o: JsonObject): com.yukselis.engine.npc.NpcDef {
        val id = at("NPC") { o.string("id") } ?: throw ContentFormatException("NPC'de 'id' eksik")
        return at("NPC $id") { parseNpc(id, o) }
    }

    private fun parseNpc(id: String, o: JsonObject): com.yukselis.engine.npc.NpcDef {
        val k = o.child("kisilik") ?: throw ContentFormatException("NPC $id: 'kisilik' eksik")
        val personality = com.yukselis.engine.npc.Personality(
            com.yukselis.engine.npc.Trait.entries.associateWith { t -> k.int(t.key) ?: throw ContentFormatException("NPC $id: kisilik.${t.key} eksik") },
        )
        val combat = o.child("savas")?.let { c ->
            val st = c.child("statlar") ?: throw ContentFormatException("NPC $id: savas.statlar eksik")
            com.yukselis.engine.npc.NpcCombat(
                stats = Stats(Stat.entries.associateWith { s -> st.int(s.key) ?: Stats.BASE_VALUE }),
                growth = statMap(c["artis"], "$id.savas.artis"),
                role = com.yukselis.engine.npc.CombatRole.fromKey(c.string("rol")),
                attackStat = c.string("stat")?.let { stat(it) } ?: Stat.STR,
                attackName = ltext(c["saldiri"], "$id.savas.saldiri"),
                prose = ltext(c["metin"], "$id.savas.metin"),
                duelProse = ltext(c["duello_metin"], "$id.savas.duello_metin"),
            )
        }
        return com.yukselis.engine.npc.NpcDef(
            id = id,
            description = ltext(o["aciklama"], "$id.aciklama"),
            personality = personality,
            values = o.child("degerler")?.let { morality(it) } ?: com.yukselis.engine.core.Morality(),
            startRelation = o.child("baslangic_iliski")?.let { com.yukselis.engine.npc.Relation().plus(relDeltas(it, "$id.baslangic_iliski")) }
                ?: com.yukselis.engine.npc.Relation(),
            goals = o.array("hedefler").map { e ->
                val g = e.jsonObject
                val gid = g.string("id") ?: throw ContentFormatException("NPC $id: hedefte 'id' eksik")
                com.yukselis.engine.npc.GoalDef(
                    id = gid,
                    priority = g.int("oncelik") ?: 1,
                    name = ltext(g["ad"], "$id.$gid.ad"),
                    days = g.int("gun") ?: 0,
                    condition = g.cond("kosul"),
                    effects = g.array("etkiler").flatMap { effects(it.jsonObject, "NPC $id.$gid") },
                )
            },
            affinity = o.child("egilim")?.map { (a, v) -> affinity(a, "$id.egilim") to v.int("$id.egilim.$a") }?.toMap() ?: emptyMap(),
            startLevel = o.int("seviye") ?: 1,
            growthRate = o.double("hiz") ?: 1.0,
            faction = o.string("fraksiyon"),
            canJoin = o.bool("yoldas"),
            ranked = o.bool("siralama"),
            knownAtStart = o.bool("bilinen"),
            presentWhen = o.cond("yaninda"),
            combat = combat,
            arcNodes = o.strings("yay_dugumleri"),
            firstClaims = o.array("ilk_unvanlar").map { e ->
                val f = e.jsonObject
                com.yukselis.engine.npc.FirstClaimDef(
                    title = f.string("unvan") ?: throw ContentFormatException("NPC $id: ilk_unvanlar.unvan eksik"),
                    level = f.int("seviye") ?: throw ContentFormatException("NPC $id: ilk_unvanlar.seviye eksik"),
                )
            },
            opinions = o.child("gorusler")?.map { (key, v) -> key to ltexts(v, "$id.gorusler.$key") }?.toMap() ?: emptyMap(),
            powerLines = o.child("guc_tepkileri")?.map { (key, v) ->
                (com.yukselis.engine.npc.PowerReaction.fromKey(key) ?: throw ContentFormatException("NPC $id: bilinmeyen güç tepkisi '$key'")) to
                    ltexts(v, "$id.guc_tepkileri.$key")
            }?.toMap() ?: emptyMap(),
            memories = o.child("hafizalar")?.map { (key, v) -> key to ltext(v, "$id.hafizalar.$key") }?.toMap() ?: emptyMap(),
            personalReward = o.array("kisisel_odul").flatMap { effects(it.jsonObject, "NPC $id.kisisel_odul") },
        )
    }

    private fun parseTrait(id: String, o: JsonObject) = com.yukselis.engine.npc.TraitDef(
        id = id,
        name = ltext(o["ad"], "$id.ad"),
        description = ltext(o["aciklama"], "$id.aciklama"),
        onPlayer = (o.string("hedef") ?: "oyuncu") == "oyuncu",
        statBonus = statMap(o["bonus"], "$id.bonus"),
        statPenalty = statMap(o["ceza"], "$id.ceza"),
        personality = o.child("kisilik")?.map { (k, v) ->
            (com.yukselis.engine.npc.Trait.fromKey(k) ?: throw ContentFormatException("iz $id: bilinmeyen kişilik '$k'")) to v.int("$id.kisilik.$k")
        }?.toMap() ?: emptyMap(),
        corruption = o.int("dikkat") ?: o.int("yozlasma") ?: 0, // Paket 4: iz Dikkat artırır; eski anahtar da okunur
    )

    private fun parseRanking(o: JsonObject): com.yukselis.engine.npc.RankingDef {
        val h = o.child("avcilar")
        val lv = h?.child("seviye")
        val rate = h?.child("hiz")
        return com.yukselis.engine.npc.RankingDef(
            firstNames = h?.array("adlar")?.map { ltext(it, "ranking.adlar") } ?: emptyList(),
            lastNames = h?.array("soyadlar")?.map { ltext(it, "ranking.soyadlar") } ?: emptyList(),
            hunters = h?.int("sayi") ?: 0,
            levelMin = lv?.int("min") ?: 1,
            levelMax = lv?.int("max") ?: 3,
            rateMin = rate?.double("min") ?: 0.6,
            rateMax = rate?.double("max") ?: 1.2,
            reactions = o.array("tepkiler").map { e ->
                val t = e.jsonObject
                com.yukselis.engine.npc.RankReaction(
                    rank = t.int("sira") ?: throw ContentFormatException("ranking.tepkiler: 'sira' eksik"),
                    effects = t.array("etkiler").flatMap { effects(it.jsonObject, "ranking.tepkiler") },
                )
            },
        )
    }

    /** Olay dosyası: `olaylar` listesi; her olay kendi `sahneler`ini taşır. */
    internal fun parseEvents(root: JsonObject): Pair<List<EventDef>, List<Scene>> {
        val events = mutableListOf<EventDef>()
        val scenes = mutableListOf<Scene>()
        root.array("olaylar").forEachIndexed { index, e ->
            val o = at("olaylar[${index + 1}]") { e.jsonObject }
            val id = at("olaylar[${index + 1}]") { o.string("id") } ?: throw ContentFormatException("olaylar[${index + 1}]: olayda 'id' eksik")
            o.only("olay $id", EVENT_KEYS)
            val own = at("olay $id") { o.array("sahneler").map { it.jsonObject } }.map { parseScene(it) }
            scenes += own
            events += at("olay $id") {
              val gun = o.child("gun")
              EventDef(
                id = id,
                acts = o.ints("perde"),
                regions = o.strings("bolge"),
                dayMin = gun?.int("min") ?: 0,
                dayMax = gun?.int("max") ?: Int.MAX_VALUE,
                condition = o.cond("kosul"),
                weight = o.double("agirlik") ?: 1.0,
                tags = o.strings("etiketler"),
                tension = o.int("gerilim") ?: 2,
                repeatable = o.bool("tekrar"),
                npcs = o.strings("npc"),
                mainArcDay = o.child("ana_yay")?.int("gun"),
                card = ltext(o["kart"], "$id.kart"),
                important = o.bool("onemli"),
                seedOnly = o.bool("yalniz_tohum"),
                camp = o.bool("kamp"),
                entry = o.string("sahne") ?: own.firstOrNull()?.id ?: throw ContentFormatException("olay $id: 'sahne' eksik"),
                location = o.strings("konum"),
              )
            }
        }
        return events to scenes
    }

    private fun parseRegion(id: String, o: JsonObject) = RegionDef(
        id = id,
        act = o.int("perde") ?: 1,
        baseDanger = o.int("tehlike") ?: 0,
        control = o.string("kontrol") ?: "canavar",
        enemies = o.strings("dusmanlar"),
        neighbors = o.strings("komsu"),
        gateChance = o.double("kapi_sansi") ?: 0.0,
        gateEnemies = o.strings("kapi_dusmanlari"),
        forage = o.strings("toplama"),
        lastAct = o.int("son_perde") ?: 4,
        condition = o.cond("kosul"),
        environment = o.string("ortam"),
    )

    /** `chapters.yaml`: `uslar` (perde → üs bölgesi) ve `bolumler` listesi (DECISIONS #130). */
    private fun parseChapters(o: JsonObject): ChapterTable {
        val bases = o.child("uslar")?.map { (k, v) ->
            (k.toIntOrNull() ?: throw ContentFormatException("chapters.uslar: '$k' perde numarası olmalı")) to v.str(k)
        }?.toMap() ?: emptyMap()
        val list = o.array("bolumler").mapIndexed { i, e ->
            val c = at("bolumler[$i]") { e.jsonObject }
            val no = at("bolumler[$i]") { c.int("no") } ?: throw ContentFormatException("chapters.bolumler[$i]: 'no' eksik")
            val where = "bolum $no"
            at(where) {
            fun req(k: String) = c.int(k) ?: throw ContentFormatException("$where: '$k' eksik")
            val ops = c.array("operasyon").map { x ->
                when (x) {
                    is JsonPrimitive -> OperationDef(LText.EMPTY, null, listOf(x.content))
                    else -> x.jsonObject.let { op ->
                        OperationDef(op["ad"]?.let { ltext(it, "$where.operasyon.ad") } ?: LText.EMPTY, op.string("bolge"), op.strings("olaylar"))
                    }
                }
            }.let { raw ->
                // Düz liste ("operasyon: [a, b]") tek operasyondur; nesneler ayrı seçeneklerdir.
                if (raw.all { it.title == LText.EMPTY && it.region == null && it.events.size == 1 } && raw.size > 1) {
                    listOf(OperationDef(LText.EMPTY, c.string("operasyon_bolge"), raw.flatMap { it.events }))
                } else raw.map { if (it.region == null && c.string("operasyon_bolge") != null) it.copy(region = c.string("operasyon_bolge")) else it }
            }
            ChapterDef(
                no = no,
                act = req("perde"),
                open = req("acilis"),
                deadline = req("son_tarih"),
                end = req("bitis"),
                title = ltext(c["baslik"], "$where.baslik"),
                goal = ltext(c["hedef"], "$where.hedef"),
                threat = c["tehdit"]?.let { ltext(it, "$where.tehdit") } ?: LText.EMPTY,
                brief = c.strings("brifing"),
                operations = ops,
                bottleneck = c.strings("darbogaz"),
                bottleneckDay = c.int("darbogaz_gun"),
                overflowEffects = c.array("tasma_etkiler").flatMap { effects(it.jsonObject, "$where.tasma_etkiler") },
                overflowText = c["tasma"]?.let { ltext(it, "$where.tasma") } ?: LText.EMPTY,
                earlyEntry = c.boolOrNull("erken") ?: true,
                countdown = c["geri_sayim"]?.let { ltext(it, "$where.geri_sayim") },
                preparations = c.array("hazirlik").map { x ->
                    val h = x.jsonObject
                    val hid = h.string("id") ?: throw ContentFormatException("$where.hazirlik: 'id' eksik")
                    com.yukselis.engine.world.PreparationDef(
                        id = hid,
                        name = ltext(h["ad"], "$where.hazirlik.$hid.ad"),
                        description = ltext(h["aciklama"], "$where.hazirlik.$hid.aciklama"),
                        result = ltext(h["sonuc"], "$where.hazirlik.$hid.sonuc"),
                        cost = h.int("bedel") ?: 1,
                        condition = h.cond("kosul"),
                        operationEffects = h.array("operasyonda").flatMap { effects(it.jsonObject, "$where.hazirlik.$hid.operasyonda") },
                    )
                },
            )
            }
        }
        return ChapterTable(list.sortedBy { it.no }, bases)
    }

    private fun parseTower(o: JsonObject): TowerDef {
        val lvl = o.child("seviye")
        return TowerDef(
            region = o.string("bolge") ?: throw ContentFormatException("kule: 'bolge' eksik"),
            condition = o.cond("kosul"),
            baseLevel = lvl?.double("taban") ?: 20.0,
            growth = lvl?.double("carpan") ?: 1.0385,
            floors = o.int("kat_sayisi") ?: 100,
            bands = o.array("bantlar").mapIndexed { i, e ->
                val b = e.jsonObject
                TowerBand(
                    min = b.int("min") ?: throw ContentFormatException("kule.bantlar[$i]: 'min' eksik"),
                    max = b.int("max") ?: throw ContentFormatException("kule.bantlar[$i]: 'max' eksik"),
                    enemies = b.strings("dusmanlar"),
                    environment = b.strings("ortam"),
                    lines = b.array("metinler").map { ltext(it, "kule.bantlar[$i].metin") },
                )
            },
            storyFloors = o.child("hikaye_katlari")?.map { (k, v) ->
                (k.toIntOrNull() ?: throw ContentFormatException("kule.hikaye_katlari: '$k' kat numarası olmalı")) to v.str(k)
            }?.toMap() ?: emptyMap(),
        )
    }

    /** `endings.yaml`: sonlar, OP MC türleri, NPC ve fraksiyon epilogları. */
    private fun fillEndings(table: EndingTable, o: JsonObject) {
        o.objectOf("sonlar")?.forEach { (id, v) ->
            val e = v.jsonObject
            table.endings[id] = EndingDef(
                id = id,
                name = ltext(e["ad"], "son.$id.ad"),
                summary = ltext(e["ozet"], "son.$id.ozet"),
                condition = e.cond("kosul"),
                scenes = e.strings("sahne").ifEmpty { throw ContentFormatException("son $id: 'sahne' eksik") },
                order = e.int("sira") ?: 0,
                hidden = e.bool("gizli"),
                fallback = e.bool("yedek"),
            )
        }
        o.objectOf("arketipler")?.forEach { (id, v) ->
            val a = v.jsonObject
            table.archetypes += ArchetypeDef(id, ltext(a["ad"], "arketip.$id.ad"), ltext(a["aciklama"], "arketip.$id.aciklama"), a.cond("kosul"))
        }
        fun lines(x: JsonObject?, kind: String) = x?.map { (id, v) ->
            id to (v as? JsonArray ?: throw ShapeException("epilog.$kind.$id: liste bekleniyordu, bulunan: ${v.brief()}")).map { l ->
                val lo = l.jsonObject
                EpilogueLine(lo.cond("kosul"), ltext(lo["metin"], "epilog.$kind.$id"))
            }
        }?.toMap() ?: emptyMap()
        val ep = o.child("epilog")
        table.npcFates += lines(ep?.child("npc"), "npc")
        table.factionFates += lines(ep?.child("fraksiyon"), "fraksiyon")
    }

    private fun parseFeat(id: String, o: JsonObject) = FeatDef(
        id = id,
        name = ltext(o["ad"], "$id.ad"),
        reactions = o.child("tepkiler")?.map { (k, v) -> k to v.int("$id.tepkiler.$k") }?.toMap() ?: emptyMap(),
        lines = o.child("satirlar")?.map { (k, v) -> k to ltext(v, "$id.satirlar.$k") }?.toMap() ?: emptyMap(),
        titleAt = o.child("unvan")?.int("esik"),
        title = o.child("unvan")?.string("id"),
    )

    internal fun parseStory(root: JsonObject): StoryFile {
        val scenes = at("sahneler") { root.array("sahneler").map { it.jsonObject } }.map { parseScene(it) }
        return StoryFile(at("baslangic") { root.string("baslangic") }, scenes)
    }

    internal fun parseNames(root: JsonObject): List<NameEntry> {
        return NameEntry.Kind.entries.flatMap { kind ->
            val group = root.objectOf(kind.tokenKey)
            group.map { (id, value) ->
                val o = value.jsonObject
                val full = ltext(o["ad"], "$id.ad")
                NameEntry(
                    id, kind, full, o["kisa_ad"]?.let { ltext(it, "$id.kisa_ad") } ?: full, o.string("zamir") ?: "they",
                    possessive = o.bool("iyelik"),
                )
            }
        }
    }

    internal fun parseTitles(root: JsonObject): List<TitleDef> {
        return root.map { (id, value) ->
            val o = value.jsonObject
            TitleDef(
                id = id,
                name = ltext(o["ad"], "$id.ad"),
                description = ltext(o["aciklama"], "$id.aciklama"),
                rarity = Rarity.fromKey(o.string("nadirlik")) ?: Rarity.COMMON,
                statBonus = statMap(o["bonus"], id),
                first = o.bool("ilk"),
                reputationCap = o.child("itibar_tavani")?.map { (k, v) -> k to v.int("$id.itibar_tavani.$k") }?.toMap() ?: emptyMap(),
            )
        }
    }

    private fun parseClass(id: String, o: JsonObject): ClassDef {
        val kind = ClassKind.fromKey(o.string("tur")) ?: throw ContentFormatException("sınıf $id: 'tur' temel/gizli/nadir/evrim olmalı")
        return ClassDef(
            id = id,
            name = ltext(o["ad"], "$id.ad"),
            description = ltext(o["aciklama"], "$id.aciklama"),
            kind = kind,
            affinity = o.string("egilim")?.let { affinity(it, id) },
            affinities = o.strings("egilimler").map { affinity(it, "$id.egilimler") },
            unlock = o.cond("kosul"),
            evolvesFrom = o.string("onceki"),
            grade = o.string("kademe")?.let { Grade.fromKey(it) ?: throw ContentFormatException("sınıf $id: bilinmeyen kademe $it") },
            growth = statMap(o["artis"], "$id.artis"),
            skill = o.string("yetenek"),
            bonus = statMap(o["bonus"], "$id.bonus"),
        )
    }

    private fun parseSkill(id: String, o: JsonObject): SkillDef {
        val cost = o.child("maliyet")
        val status = o.child("durum")?.let { d ->
            StatusApplication(
                effect = d.string("etki") ?: throw ContentFormatException("yetenek $id: durum.etki eksik"),
                chance = d.double("sans") ?: 1.0,
                duration = d.int("sure") ?: 1,
            )
        }
        return SkillDef(
            id = id,
            name = ltext(o["ad"], "$id.ad"),
            description = ltext(o["aciklama"], "$id.aciklama"),
            type = SkillType.fromKey(o.string("tur")),
            rarity = Rarity.fromKey(o.string("nadirlik")) ?: Rarity.COMMON,
            costMp = cost?.int("mp") ?: 0,
            costStamina = cost?.int("dayanim") ?: 0,
            cooldown = o.int("bekleme") ?: 0,
            stat = o.string("stat")?.let { stat(it) },
            base = o.int("taban") ?: 0,
            multiplier = o.double("kat") ?: 0.0,
            target = SkillTarget.fromKey(o.string("hedef")),
            heals = o.bool("iyilestirme"),
            status = status,
            evolutions = o.strings("evrim"),
            penalty = statMap(o["ceza"], "$id.ceza"),
            tags = o.strings("etiketler"),
            affinity = o.string("egilim")?.let { affinity(it, "$id.egilim") },
        )
    }

    private fun parseFusion(o: JsonObject): FusionRecipe {
        val id = o.string("id") ?: throw ContentFormatException("kaynaştırma: 'id' eksik")
        return FusionRecipe(
            id = id,
            inputs = o.strings("girdiler"),
            condition = o.cond("kosul"),
            result = o.string("sonuc") ?: throw ContentFormatException("kaynaştırma $id: 'sonuc' eksik"),
        )
    }

    private fun parseItem(id: String, o: JsonObject): ItemDef {
        val use = o.child("kullan")?.let { u -> ItemUse(
                hp = u.int("hp") ?: 0,
                mp = u.int("mp") ?: 0,
                cures = u.strings("temizle"),
                damage = u.int("hasar") ?: 0,
                inflicts = u.string("durum"),
            )
        }
        return ItemDef(
            id = id,
            name = ltext(o["ad"], "$id.ad"),
            description = ltext(o["aciklama"], "$id.aciklama"),
            type = ItemType.fromKey(o.string("tur")),
            rarity = Rarity.fromKey(o.string("nadirlik")) ?: Rarity.COMMON,
            value = o.int("deger") ?: 0,
            use = use,
        )
    }

    private fun parseRecipe(id: String, o: JsonObject) = RecipeDef(
        id = id,
        profession = o.string("meslek") ?: throw ContentFormatException("tarif $id: 'meslek' eksik"),
        inputs = o.child("girdiler")?.map { (k, v) -> k to v.int("$id.girdiler.$k") }?.toMap() ?: emptyMap(),
        output = o.string("sonuc") ?: throw ContentFormatException("tarif $id: 'sonuc' eksik"),
        count = o.int("adet") ?: 1,
        minLevel = o.int("seviye") ?: 1,
        xp = o.int("xp") ?: 10,
    )

    private fun parseDaily(id: String, o: JsonObject) = DailyTemplate(
        id = id,
        title = ltext(o["baslik"], "$id.baslik"),
        description = ltext(o["aciklama"], "$id.aciklama"),
        kind = o.string("tur") ?: throw ContentFormatException("günlük $id: 'tur' eksik"),
        steps = o.int("adim") ?: 1,
        xp = o.int("xp") ?: 0,
        condition = o.cond("kosul"),
    )

    private fun parseScene(o: JsonObject): Scene {
        val id = at("sahne") { o.string("id") } ?: throw ContentFormatException("Sahnede 'id' eksik")
        val where = "sahne $id"
        o.only(where, SCENE_KEYS)
        fun <R> items(key: String, label: String, f: (JsonObject, String) -> R): List<R> =
            at(where) { o.array(key) }.mapIndexed { i, e -> "$where $label ${i + 1}".let { w -> at(w) { f(e.jsonObject, w) } } }
        return Scene(
            id = id,
            place = at(where) { o.string("yer") },
            paragraphs = items("paragraflar", "paragraf") { p, w -> parseParagraph(p, id, w) },
            notices = items("bildirimler", "bildirim") { n, _ -> parseNotice(n, id) },
            choices = at(where) { o.array("secenekler") }.mapIndexed { i, e -> parseChoice(at("$where seçenek ${i + 1}") { e.jsonObject }, id) },
            isEnding = at(where) { o.bool("son") },
            insights = items("sezgiler", "sezgi") { i, _ ->
                Insight(
                    narration = i.bool("anlati"),
                    text = ltext(i["metin"], "$id.sezgi"),
                    condition = i.cond("kosul") ?: throw ContentFormatException("$id: sezgide 'kosul' eksik"),
                )
            },
            companionLines = items("yoldas_tepkileri", "yoldaş tepkisi") { c, _ ->
                com.yukselis.engine.story.CompanionLine(
                    npc = c.string("npc") ?: throw ContentFormatException("$id: yoldas_tepkileri.npc eksik"),
                    text = ltext(c["metin"], "$id.yoldas_tepkisi"),
                    condition = c.cond("kosul"),
                )
            },
        )
    }

    private fun parseParagraph(o: JsonObject, sceneId: String, where: String): Paragraph {
        // Kısa biçim: {"tr": ..., "en": ...} (isteğe bağlı "kosul"); uzun biçim: {"metin": {...}, "kosul": {...}}
        return if ("metin" in o) {
            o.only(where, PARAGRAPH_LONG_KEYS)
            Paragraph(ltext(o["metin"], "$sceneId.paragraf"), o.cond("kosul"))
        } else {
            o.only(where, PARAGRAPH_KEYS)
            Paragraph(ltext(o, "$sceneId.paragraf"), o.cond("kosul"))
        }
    }

    private fun parseNotice(o: JsonObject, sceneId: String): SceneNotice = SceneNotice(
        notice = Notice(
            kind = NoticeKind.fromKey(o.string("tur")),
            title = ltext(o["baslik"], "$sceneId.bildirim.baslik"),
            lines = o.array("satirlar").map { ltext(it, "$sceneId.bildirim.satir") },
            rarity = Rarity.fromKey(o.string("nadirlik")),
        ),
        condition = o.cond("kosul"),
    )

    private fun parseChoice(o: JsonObject, sceneId: String): ChoiceDef {
        val id = at("sahne $sceneId seçenek") { o.string("id") } ?: throw ContentFormatException("$sceneId: seçenekte 'id' eksik")
        val where = "sahne $sceneId seçenek $id"
        o.only(where, CHOICE_KEYS)
        return at(where) {
            ChoiceDef(
                id = id,
                label = ltext(o["etiket"], "$sceneId.$id.etiket"),
                requires = o.cond("gerekli"),
                showWhen = o.cond("goster"),
                effects = o.array("etkiler").flatMap { effects(it.jsonObject, "$sceneId.$id") },
                next = o.string("sonraki"),
                kind = ChoiceKind.fromKey(o.string("tur")),
                chronicle = o["kronik"]?.let { ltext(it, "$sceneId.$id.kronik") },
                chronicleWeight = o.int("kronik_agirlik"),
                check = o.child("zar")?.let { z ->
                    z.only("$where zar", DICE_KEYS)
                    inKey("zar") {
                        DiceCheck(
                            stat = stat(z.string("stat") ?: throw ContentFormatException("$sceneId.$id: zar.stat eksik")),
                            difficulty = z.int("zorluk") ?: throw ContentFormatException("$sceneId.$id: zar.zorluk eksik"),
                            oneShot = z.bool("tek"),
                            failNext = z.string("basarisiz"),
                            failEffects = z.array("basarisiz_etkiler").flatMap { effects(it.jsonObject, "$sceneId.$id.basarisiz") },
                        )
                    }
                },
            )
        }
    }

    fun condition(o: JsonObject, endings: EndingTable = EndingTable.current): Condition {
        val parts = o.flatMap { (key, value) ->
            inKey("koşul '$key'") { conditionPart(key, value, endings) }
        }
        return parts.singleOrNull() ?: Condition.All(parts)
    }

    private fun conditionPart(key: String, value: JsonElement, endings: EndingTable): List<Condition> {
        return when (key) {
                "stat" -> value.jsonObject.map { (k, v) -> Condition.StatAtLeast(stat(k), v.int(k)) }
                // Tek bayrak ya da liste (hepsi): `bayrak_yok: [a, b]`.
                "bayrak" -> flagList(value, key).map { Condition.HasFlag(it) }
                "bayrak_yok" -> flagList(value, key).map { Condition.LacksFlag(it) }
                "herhangi" -> listOf(Condition.AnyOf((value as? JsonArray ?: throw ShapeException("liste bekleniyordu, bulunan: ${value.brief()}"))
                    .map { condition(it.jsonObject, endings) }))
                "degisken_min" -> value.jsonObject.map { (k, v) -> Condition.VarAtLeast(k, v.int(k)) }
                "degisken_max" -> value.jsonObject.map { (k, v) -> Condition.VarAtMost(k, v.int(k)) }
                "ahlak_min" -> value.jsonObject.map { (k, v) -> Condition.MoralityAtLeast(axis(k), v.int(k)) }
                "ahlak_max" -> value.jsonObject.map { (k, v) -> Condition.MoralityAtMost(axis(k), v.int(k)) }
                "seviye_min" -> listOf(Condition.LevelAtLeast(value.int(key)))
                "egilim_min" -> value.jsonObject.map { (k, v) -> Condition.AffinityAtLeast(affinity(k, key), v.int(k)) }
                "yetenek" -> listOf(Condition.HasSkill(value.str(key)))
                "unvan" -> listOf(Condition.HasTitle(value.str(key)))
                "sinif" -> listOf(Condition.HasClass(value.str(key)))
                "esya" -> value.jsonObject.map { (k, v) -> Condition.HasItem(k, v.int(k)) }
                "itibar_min" -> value.jsonObject.map { (k, v) -> Condition.ReputationAtLeast(k, v.int(k)) }
                "itibar_max" -> value.jsonObject.map { (k, v) -> Condition.ReputationAtMost(k, v.int(k)) }
                "dikkat_min" -> listOf(Condition.AttentionAtLeast(value.int(key)))
                "dikkat_max" -> listOf(Condition.AttentionAtMost(value.int(key)))
                "yozlasma_min" -> listOf(Condition.CorruptionAtLeast(value.int(key)))
                "oz_kristali_min" -> listOf(Condition.CrystalsAtLeast(value.int(key)))
                "gizli_fark_min" -> listOf(Condition.HiddenGapAtLeast(value.int(key)))
                "bolge" -> listOf(Condition.InRegion(value.str(key)))
                "bolum" -> value.int(key).let { listOf(Condition.ChapterAtLeast(it), Condition.ChapterAtMost(it)) }
                "bolum_min" -> listOf(Condition.ChapterAtLeast(value.int(key)))
                "bolum_max" -> listOf(Condition.ChapterAtMost(value.int(key)))
                "gorevde" -> listOf(Condition.OnMission(value.jsonPrimitive.let { it.booleanOrNull ?: throw ShapeException("true ya da false bekleniyordu, bulunan: ${it.brief()}") }))
                "gorev_turu" -> listOf(Condition.OnMission(true, value.str(key)))
                "perde" -> listOf(Condition.InAct(value.int(key)))
                "gun_min" -> listOf(Condition.DayAtLeast(value.int(key)))
                "gun_max" -> listOf(Condition.DayAtMost(value.int(key)))
                "gorev" -> value.jsonObject.map { (k, v) ->
                    Condition.QuestIs(k, QuestStatus.fromKey(v.str(k)) ?: throw ShapeException("görev $k: durum basla/tamam/basarisiz olmalı"))
                }
                // ---- Aşama 5 ----
                "npc_hayatta" -> listOf(Condition.NpcAlive(value.str(key)))
                "npc_olu" -> listOf(Condition.NpcDead(value.str(key)))
                "npc_gitti" -> listOf(Condition.NpcGoneCond(value.str(key)))
                "yoldas" -> listOf(Condition.IsCompanion(value.str(key)))
                "iliski_min" -> value.jsonObject.flatMap { (npc, v) -> relDeltas(v.jsonObject, "iliski_min.$npc").map { (a, n) -> Condition.RelationAtLeast(npc, a, n) } }
                "iliski_max" -> value.jsonObject.flatMap { (npc, v) -> relDeltas(v.jsonObject, "iliski_max.$npc").map { (a, n) -> Condition.RelationAtMost(npc, a, n) } }
                "npc_fraksiyon" -> value.jsonObject.map { (npc, v) -> Condition.NpcInFaction(npc, v.str(npc)) }
                "npc_isaret" -> value.jsonObject.map { (npc, v) -> Condition.NpcMarked(npc, v.str(npc)) }
                "npc_seviye_min" -> value.jsonObject.map { (npc, v) -> Condition.NpcLevelAtLeast(npc, v.int(npc)) }
                "hafiza" -> value.jsonObject.map { (npc, v) -> Condition.Remembers(npc, v.str(npc)) }
                "bilgi" -> listOf(Condition.Knows(value.str(key)))
                "npc_savasabilir" -> listOf(Condition.NpcCanFight(value.str(key)))
                "lider_fraksiyon" -> listOf(Condition.TopReputation(value.str(key), LEADER_POOL))
                "yoldas_yer" -> listOf(if ((value as? JsonPrimitive)?.content == "false") Condition.NoPartyRoom else Condition.PartyRoom)
                "gorunen_seviye_min" -> listOf(Condition.PublicLevelAtLeast(value.int(key)))
                "gorunen_seviye_max" -> listOf(Condition.PublicLevelAtMost(value.int(key)))
                "iz" -> listOf(Condition.HasTrait(value.str(key)))
                // ---- Aşama 7 ----
                "kademe_min" -> listOf(Condition.GradeAtLeast(Grade.fromKey(value.str(key)) ?: throw ShapeException("F–S olmalı")))
                "ordu_min" -> listOf(Condition.ArmyAtLeast(value.int(key)))
                "yoldas_sayisi_max" -> listOf(Condition.CompanionsAtMost(value.int(key)))
                "oz" -> listOf(Condition.HasEssence(value.str(key)))
                "yol" -> listOf(Condition.HasPath(value.str(key)))
                "son_uygun" -> listOf(Condition.EndingEligible(value.str(key), endings))
                "hicbir_son" -> listOf(Condition.NoEnding(endings))
                "son" -> listOf(Condition.EndingIs(value.str(key)))
                else -> throw ShapeException("bilinmeyen koşul")
        }
    }

    private fun effects(o: JsonObject, where: String): List<Effect> = o.flatMap { (key, value) ->
        effect(key, value, where)
    }

    private fun effect(key: String, value: JsonElement, where: String): List<Effect> = inKey("etki '$key'") {
        when (key) {
            "bayrak" -> listOf(Effect.SetFlag(value.str(key)))
            "bayrak_kaldir" -> listOf(Effect.ClearFlag(value.str(key)))
            "degisken" -> value.jsonObject.map { (k, v) -> Effect.AddVar(k, v.int(k)) }
            "ahlak" -> value.jsonObject.map { (k, v) -> Effect.ShiftMorality(axis(k), v.int(k)) }
            "itibar" -> value.jsonObject.map { (k, v) -> Effect.ShiftReputation(k, v.int(k)) }
            "xp" -> listOf(Effect.GainXp(value.jsonPrimitive.longOrNull ?: throw ContentFormatException("$where: xp sayı olmalı")))
            "gun" -> listOf(Effect.AdvanceDays(value.int(key)))
            "stat" -> value.jsonObject.map { (k, v) -> Effect.AddStat(stat(k), v.int(k)) }
            "unvan" -> listOf(Effect.GrantTitle(value.str(key)))
            "egilim" -> value.jsonObject.map { (k, v) -> Effect.ShiftAffinity(affinity(k, where), v.int(k)) }
            "yetenek" -> listOf(Effect.GrantSkill(value.str(key)))
            "yetenek_xp" -> value.jsonObject.map { (k, v) -> Effect.SkillXp(k, v.int(k)) }
            "esya" -> value.jsonObject.map { (k, v) -> Effect.AddItem(k, v.int(k)) }
            "kredi" -> listOf(Effect.AddCredits(value.int(key)))
            "oz_kristali" -> listOf(Effect.AddCrystals(value.int(key)))
            "oz" -> value.jsonObject.map { (k, v) -> Effect.EssenceInsight(k, v.int(k)) }
            "gunluk" -> value.jsonObject.map { (k, v) -> Effect.DailyProgress(k, v.int(k)) }
            "meslek_teklifi" -> listOf(Effect.OfferProfession)
            "can" -> listOf(Effect.AddHp(value.int(key)))
            "arayuz" -> listOf(Effect.UnlockTab(value.str(key)))
            "savas" -> listOf(Effect.StartCombat(combatSpec(value.jsonObject, where)))
            "tohum" -> listOf(
                (value.jsonObject).let { t ->
                    // `gecikme: 3` ya da `gecikme: { min, max }`.
                    val delay = t["gecikme"] as? JsonObject
                    val fixed = if (delay == null) t.int("gecikme") else null
                    Effect.PlantSeed(
                        eventId = t.string("olay") ?: throw ContentFormatException("$where: tohum.olay eksik"),
                        minDelay = delay?.int("min") ?: fixed ?: 1,
                        maxDelay = delay?.int("max") ?: delay?.int("min") ?: fixed ?: 1,
                        // Koşul ham metin (JSON) olarak saklanır (kayda girer); vadesinde ayrıştırılır.
                        condition = t.child("kosul")?.let { c -> inKey("tohum.kosul") { condition(c) }; c.toString() },
                        npc = t.string("npc"),
                        reminder = t["hatirlatma"]?.let { ltext(it, "$where.tohum.hatirlatma") },
                    )
                },
            )
            "dikkat" -> listOf(Effect.ShiftAttention(value.int(key)))
            "gizle" -> listOf(Effect.ShiftAttention(-value.int(key)))
            "yozlasma" -> listOf(Effect.ShiftCorruption(value.int(key)))
            "aciga_vur" -> listOf(Effect.Reveal)
            "efsane" -> listOf(Effect.Feat(value.str(key)))
            "gorev" -> value.jsonObject.map { (k, v) ->
                Effect.SetQuest(k, QuestStatus.fromKey(v.str(k)) ?: throw ContentFormatException("$where: görev $k durumu basla/tamam/basarisiz"))
            }
            "bolge" -> listOf(Effect.MoveTo(value.str(key)))
            "tehlike" -> value.jsonObject.map { (k, v) -> Effect.ShiftDanger(k, v.int(k)) }
            "kontrol" -> value.jsonObject.map { (k, v) -> Effect.SetControl(k, v.str(k)) }
            "mana" -> listOf(Effect.AddMp(value.int(key)))
            // ---- Aşama 5 ----
            "iliski" -> value.jsonObject.map { (npc, v) -> Effect.ShiftRelation(npc, relDeltas(v.jsonObject, "$where.iliski.$npc")) }
            "hafiza" -> listOf(
                value.jsonObject.let { h ->
                    Effect.AddMemory(
                        npc = h.string("npc") ?: throw ContentFormatException("$where: hafiza.npc eksik"),
                        memory = h.string("id") ?: throw ContentFormatException("$where: hafiza.id eksik"),
                        weight = h.int("agirlik") ?: 10,
                    )
                },
            )
            "npc_ol" -> listOf(Effect.KillNpc(value.str(key)))
            "yoldas_katil" -> listOf(Effect.JoinParty(value.str(key)))
            "yoldas_ayril" -> listOf(Effect.LeaveParty(value.str(key)))
            "npc_gitti" -> listOf(Effect.NpcGone(value.str(key)))
            "npc_fraksiyon" -> value.jsonObject.map { (npc, v) -> Effect.SetNpcFaction(npc, v.str(npc)) }
            "tanis" -> listOf(Effect.MeetNpc(value.str(key)))
            "npc_seviye" -> value.jsonObject.map { (npc, v) -> Effect.NpcLevel(npc, v.int(npc)) }
            "npc_iz" -> value.jsonObject.map { (npc, v) -> Effect.NpcTrait(npc, v.str(npc)) }
            "npc_isaret" -> value.jsonObject.map { (npc, v) -> Effect.NpcMark(npc, v.str(npc)) }
            "iz" -> listOf(Effect.PlayerTrait(value.str(key)))
            "bilgi" -> listOf(Effect.Learn(value.str(key)))
            "yalan" -> listOf(
                value.jsonObject.let { y ->
                    Effect.TellLie(
                        npc = y.string("npc") ?: throw ContentFormatException("$where: yalan.npc eksik"),
                        topic = y.string("konu") ?: throw ContentFormatException("$where: yalan.konu eksik"),
                    )
                },
            )
            "kisisel_gorev" -> value.jsonObject.map { (npc, v) ->
                Effect.PersonalQuest(npc, QuestStatus.fromKey(v.str(npc)) ?: throw ContentFormatException("$where: kisisel_gorev durumu basla/tamam/basarisiz"))
            }
            "npc_odul" -> listOf(Effect.NpcReward(value.str(key)))
            "ordu" -> value.jsonObject.map { (u, v) -> Effect.AddArmy(u, v.int(u)) }
            "ordu_kazan" -> listOf(Effect.GrowArmy(value.int(key)))
            // ---- Aşama 7 ----
            "xp_seviye" -> listOf(Effect.GainLevelXp(value.int(key)))
            "kule_kat" -> listOf(Effect.TowerFloor(value.int(key)))
            "yol" -> listOf(Effect.SetPath(value.str(key)))
            else -> throw ContentFormatException("$where: bilinmeyen etki '$key'")
        }
    }

    private fun combatSpec(o: JsonObject, where: String) = CombatSpec(
        enemies = o.strings("dusmanlar").ifEmpty { throw ContentFormatException("$where: savaşta 'dusmanlar' boş") },
        environment = o.strings("ortam"),
        win = o.string("kazan") ?: throw ContentFormatException("$where: savaşta 'kazan' sahnesi eksik"),
        lose = o.string("kaybet"),
        flee = o.string("kac"),
    )

    private fun parseAttack(o: JsonObject, where: String): EnemyAttack {
        val id = o.string("id") ?: throw ContentFormatException("$where: saldırıda 'id' eksik")
        return EnemyAttack(
            id = id,
            name = ltext(o["ad"], "$where.$id.ad"),
            stat = o.string("stat")?.let { stat(it) } ?: Stat.STR,
            base = o.int("taban") ?: 0,
            multiplier = o.double("kat") ?: 1.0,
            tags = o.strings("etiketler"),
            status = o.child("durum")?.let { d ->
                StatusApplication(d.string("etki") ?: throw ContentFormatException("$where.$id: durum.etki eksik"), d.double("sans") ?: 1.0, d.int("sure") ?: 1)
            },
            cooldown = o.int("bekleme") ?: 0,
            prose = ltext(o["metin"], "$where.$id.metin"),
        )
    }

    private fun parseEnemy(id: String, o: JsonObject): EnemyDef {
        val level = o.int("seviye") ?: throw ContentFormatException("düşman $id: 'seviye' eksik")
        val statsObj = o.child("statlar") ?: throw ContentFormatException("düşman $id: 'statlar' eksik")
        val stats = Stats(Stat.entries.associateWith { s -> statsObj.int(s.key) ?: throw ContentFormatException("düşman $id: statlar.${s.key} eksik") })
        return EnemyDef(
            id = id,
            name = ltext(o["ad"], "$id.ad"),
            description = ltext(o["aciklama"], "$id.aciklama"),
            hook = ltext(o["kanca"], "$id.kanca"),
            level = level,
            grade = o.string("kademe")?.let { Grade.fromKey(it) ?: throw ContentFormatException("düşman $id: bilinmeyen kademe") } ?: Grade.forLevel(level),
            maxHp = o.int("can") ?: throw ContentFormatException("düşman $id: 'can' eksik"),
            stats = stats,
            behavior = o.string("davranis")?.let { k ->
                Behavior.entries.firstOrNull { it.key == k } ?: throw ContentFormatException("düşman $id: bilinmeyen davranış '$k'")
            } ?: Behavior.AGGRESSIVE,
            intelligent = o.bool("zeki"),
            weakness = o.string("zaaf"),
            weaknessText = o["zaaf_metin"]?.let { ltext(it, "$id.zaaf_metin") },
            attacks = o.array("saldirilar").map { parseAttack(it.jsonObject, id) },
            xp = o.long("xp") ?: 0,
            credits = o.int("kredi") ?: 0,
            loot = o.child("ganimet")?.let { g -> g.keys.associateWith { k -> g.double(k) ?: 0.0 } } ?: emptyMap(),
            tags = o.strings("etiketler"),
            boss = o.bool("boss"),
            phases = o.array("fazlar").map { e ->
                val f = e.jsonObject
                BossPhase(
                    threshold = f.int("esik") ?: throw ContentFormatException("düşman $id: fazda 'esik' eksik"),
                    text = ltext(f["metin"], "$id.faz.metin"),
                    buff = statMap(f["guclenme"], "$id.faz.guclenme"),
                    attack = f.child("saldiri")?.let { parseAttack(it, "$id.faz") },
                )
            },
        )
    }

    private fun parseAwakening(id: String, o: JsonObject) = AwakeningDef(
        id = id,
        title = ltext(o["baslik"], "$id.baslik"),
        // Satır düz {tr, en} ya da koşullu {metin: {tr, en}, kosul: {…}} olabilir.
        lines = o.array("satirlar").map { e -> (e as? JsonObject)?.get("metin")?.let { ltext(it, "$id.satir") } ?: ltext(e, "$id.satir") },
        condition = o.cond("kosul") ?: throw ContentFormatException("uyanış $id: 'kosul' eksik"),
        effects = o.array("etkiler").flatMap { effects(it.jsonObject, "uyanış $id") },
        lineConditions = o.array("satirlar").map { e -> (e as? JsonObject)?.cond("kosul") },
    )

    private fun ltext(e: JsonElement?, where: String): LText {
        val o = (e as? JsonObject) ?: throw ContentFormatException("$where: {tr, en} metni bekleniyordu")
        return LText(o.string("tr") ?: "", o.string("en") ?: "")
    }

    private fun statMap(e: JsonElement?, where: String): Map<Stat, Int> =
        e.orNull()?.let { m -> inKey(where) { m.jsonObject.map { (k, v) -> stat(k) to v.int("$where.$k") }.toMap() } } ?: emptyMap()

    private fun stat(key: String): Stat = Stat.fromKey(key) ?: throw ShapeException("bilinmeyen stat '$key'")

    private fun axis(key: String): MoralAxis = MoralAxis.fromKey(key) ?: throw ShapeException("bilinmeyen ahlak ekseni '$key'")

    private fun affinity(key: String, where: String): Affinity =
        Affinity.fromKey(key) ?: throw ContentFormatException("$where: bilinmeyen eğilim '$key'")

    // ---------------------------------------------------------------- Biçim yardımcıları
    // Yanlış biçim (eşlem yerine metin, sayı yerine yazı…) kotlinx'in IllegalArgumentException'ı yerine [ShapeException]
    // fırlatır; en yakın [at] sarmalayıcısı sahne/olay/tanım kimliğini, [inFile] dosya adını ekler.

    /** Yeri henüz bilinmeyen biçim hatasına yer ekler ("sahne x seçenek y: …"). */
    private inline fun <T> at(where: String, block: () -> T): T = try {
        block()
    } catch (e: ShapeException) {
        throw ContentFormatException("$where: ${e.message}")
    }

    /** Ara düzey (koşul ya da etki anahtarı): hata yersiz kalır, yalnız anahtar adı eklenir. */
    private inline fun <T> inKey(what: String, block: () -> T): T = try {
        block()
    } catch (e: ShapeException) {
        throw ShapeException("$what: ${e.message}")
    }

    /** Biçim hatasının başına dosya adını koyar; ad bilinmiyorsa (ikili önbellek) hata olduğu gibi çıkar. */
    private inline fun <T> inFile(file: String?, block: () -> T): T = try {
        block()
    } catch (e: ContentFormatException) {
        throw if (file == null) e else ContentFormatException("$file: ${e.message}")
    }

    private fun JsonElement.brief(): String = when (this) {
        is JsonNull -> "boş değer"
        is JsonObject -> "eşlem {" + keys.take(3).joinToString() + (if (size > 3) ", …" else "") + "}"
        is JsonArray -> "liste ($size öğe)"
        is JsonPrimitive -> "'" + content.take(40) + "'"
    }

    private fun JsonElement?.orNull(): JsonElement? = this?.takeUnless { it is JsonNull }

    private val JsonElement.jsonObject: JsonObject
        get() = this as? JsonObject ?: throw ShapeException("eşlem (map) bekleniyordu, bulunan: ${brief()}")

    private val JsonElement.jsonPrimitive: JsonPrimitive
        get() = this as? JsonPrimitive ?: throw ShapeException("tek değer bekleniyordu, bulunan: ${brief()}")

    /** Alt eşlem; anahtar yoksa (ya da boşsa) null, başka biçimdeyse hata. */
    private fun JsonObject.child(key: String): JsonObject? =
        this[key].orNull()?.let { it as? JsonObject ?: throw ShapeException("'$key': eşlem (map) bekleniyordu, bulunan: ${it.brief()}") }

    private fun JsonObject.cond(key: String): Condition? = child(key)?.let { c -> inKey("'$key'") { condition(c) } }

    /** Tek değer; anahtar yoksa null, eşlem ya da listeyse hata. */
    private fun JsonObject.prim(key: String): JsonPrimitive? =
        this[key].orNull()?.let { it as? JsonPrimitive ?: throw ShapeException("'$key': tek değer bekleniyordu, bulunan: ${it.brief()}") }

    private fun JsonObject.string(key: String): String? = prim(key)?.content

    // Anahtar yazılmış ama okunamıyorsa varsayılana düşülmez (`son: yes`, `gerilim: "3.5"`): hata.
    private fun JsonObject.int(key: String): Int? =
        prim(key)?.let { it.intOrNull ?: throw ShapeException("'$key': tam sayı bekleniyordu, bulunan: ${it.brief()}") }

    private fun JsonObject.long(key: String): Long? =
        prim(key)?.let { it.longOrNull ?: throw ShapeException("'$key': tam sayı bekleniyordu, bulunan: ${it.brief()}") }

    private fun JsonObject.double(key: String): Double? =
        prim(key)?.let { it.doubleOrNull ?: throw ShapeException("'$key': sayı bekleniyordu, bulunan: ${it.brief()}") }

    private fun JsonObject.boolOrNull(key: String): Boolean? =
        prim(key)?.let { it.booleanOrNull ?: throw ShapeException("'$key': true ya da false bekleniyordu, bulunan: ${it.brief()}") }

    private fun JsonObject.bool(key: String): Boolean = boolOrNull(key) ?: false

    private fun JsonObject.ints(key: String): List<Int> = when (val v = this[key].orNull()) {
        null -> emptyList()
        is JsonArray -> v.map { it.int(key) }
        is JsonPrimitive -> listOf(v.int(key))
        else -> throw ShapeException("'$key': sayı ya da sayı listesi bekleniyordu, bulunan: ${v.brief()}")
    }

    /** Tek değer ya da liste: `bolge: orman` ya da `bolge: [orman, carsi]`. */
    private fun JsonObject.strings(key: String): List<String> = when (val v = this[key].orNull()) {
        null -> emptyList()
        is JsonPrimitive -> listOf(v.content)
        is JsonArray -> v.map { it.str(key) }
        else -> throw ShapeException("'$key': metin ya da metin listesi bekleniyordu, bulunan: ${v.brief()}")
    }

    private fun JsonObject.objectOf(key: String): JsonObject = child(key) ?: JsonObject(emptyMap())

    private fun JsonObject.array(key: String): JsonArray =
        this[key].orNull()?.let { it as? JsonArray ?: throw ShapeException("'$key': liste bekleniyordu, bulunan: ${it.brief()}") } ?: JsonArray(emptyList())

    /** Tanınmayan anahtar sessizce yok sayılmaz (ör. seçenekte `goster` yerine `kosul`). */
    private fun JsonObject.only(where: String, allowed: Set<String>) {
        val unknown = keys.filter { it !in allowed }
        if (unknown.isNotEmpty()) {
            throw ContentFormatException("$where: bilinmeyen anahtar ${unknown.joinToString { "'$it'" }} (geçerli: ${allowed.joinToString()})")
        }
    }

    private val SCENE_KEYS = setOf("id", "yer", "paragraflar", "bildirimler", "secenekler", "son", "sezgiler", "yoldas_tepkileri")
    private val PARAGRAPH_KEYS = setOf("tr", "en", "kosul")
    private val PARAGRAPH_LONG_KEYS = setOf("metin", "kosul")
    private val CHOICE_KEYS = setOf("id", "etiket", "gerekli", "goster", "etkiler", "sonraki", "tur", "kronik", "kronik_agirlik", "zar")
    private val DICE_KEYS = setOf("stat", "zorluk", "tek", "basarisiz", "basarisiz_etkiler")
    private val EVENT_KEYS = setOf(
        "id", "perde", "bolge", "gun", "kosul", "agirlik", "etiketler", "gerilim", "tekrar", "npc", "ana_yay", "kart", "onemli",
        "yalniz_tohum", "kamp", "sahne", "sahneler", "konum",
    )

    private fun JsonElement.int(where: String): Int =
        (this as? JsonPrimitive)?.intOrNull ?: throw ShapeException("$where: tam sayı bekleniyordu, bulunan: ${brief()}")

    /** "İlk fraksiyon eğilimi" yarışan fraksiyonlar (Kadimler insan kampı değildir). */
    private val LEADER_POOL = listOf("lonca", "sessiz_ag", "siginak", "yukselenler")

    private fun flagList(value: JsonElement, where: String): List<String> =
        (value as? JsonArray)?.map { it.str(where) } ?: listOf(value.str(where))

    private fun JsonElement.str(where: String): String =
        (this as? JsonPrimitive)?.contentOrNull ?: throw ShapeException("$where: metin bekleniyordu, bulunan: ${brief()}")
}
