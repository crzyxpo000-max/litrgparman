package com.yukselis.engine.save

import com.yukselis.engine.combat.AllyState
import com.yukselis.engine.combat.CombatSpec
import com.yukselis.engine.npc.Hunter
import com.yukselis.engine.npc.Memory
import com.yukselis.engine.npc.NpcState
import com.yukselis.engine.npc.NpcStatus
import com.yukselis.engine.npc.RelAxis
import com.yukselis.engine.npc.Relation
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.booleanOrNull
import com.yukselis.engine.combat.CombatState
import com.yukselis.engine.combat.EnemyMemory
import com.yukselis.engine.combat.EnemyState
import com.yukselis.engine.combat.LogEntry
import com.yukselis.engine.combat.Stance
import com.yukselis.engine.combat.StatusInstance
import com.yukselis.engine.core.DailyQuest
import com.yukselis.engine.i18n.LText
import com.yukselis.engine.world.DayState
import com.yukselis.engine.world.Gate
import com.yukselis.engine.world.QuestStatus
import com.yukselis.engine.world.RegionState
import com.yukselis.engine.world.Seed
import kotlinx.serialization.json.JsonElement
import com.yukselis.engine.core.GameMode
import com.yukselis.engine.core.HistoryEntry
import com.yukselis.engine.core.Morality
import com.yukselis.engine.core.PlayerState
import com.yukselis.engine.core.ProfessionState
import com.yukselis.engine.core.PromptKind
import com.yukselis.engine.core.SkillState
import com.yukselis.engine.core.SystemPrompt
import com.yukselis.engine.core.WorldState
import com.yukselis.engine.system.Affinity
import com.yukselis.engine.system.AffinityVector
import com.yukselis.engine.system.Grade
import com.yukselis.engine.system.Stat
import com.yukselis.engine.system.Stats
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

class SaveFormatException(message: String) : RuntimeException(message)

data class SaveData(val state: WorldState, val savedAtMillis: Long)

/**
 * Kayıt dosyası biçimi (sürümlü JSON). Elle yazıldı: alan adları sabit kalır, eksik alanlar
 * varsayılana düşer, yeni sürümlere geçiş (migration) burada yapılır.
 *
 * Sürümler:
 *  - v1 (Aşama 1): temel durum. Eğilimler `egilim_*` değişkenleriydi.
 *  - v2 (Aşama 2): eğilim vektörü, sınıf, kademe kapısı, yetenekler, envanter, meslek, Öz,
 *    "İlk" unvan kaydı, istem kuyruğu, Günlük Görev, dönüş yığını. v1 → v2: `egilim_*`
 *    değişkenleri eğilim vektörüne taşınır ve değişkenlerden silinir.
 *    Aşama 3 (alan ekleme, sürüm aynı): süren savaş, düşman hafızası, İkinci Şans kademeleri, ölüm.
 *    Aşama 4 (alan ekleme): bölge, bölge durumları, tohumlar, gün durumu, görevler, Dikkat, Yozlaşma,
 *    görünen seviye, efsane. Eksik alanlar varsayılana düşer; eski kayıtlar açılır.
 *  - v3 (Aşama 5): NPC durumları (4 eksen, hafıza, hedef, seviye, fraksiyon, yoldaşlık), prosedürel
 *    avcılar, bilgi günlüğü, izler, ordu, odak NPC, tohumun NPC'si, savaştaki yoldaşlar.
 *    v2 → v3: `iliski_<npc>` değişkenleri NPC'nin Güven eksenine (yarısı Bağlılığa) taşınır;
 *    `iliski_deniz_guven` → Deniz'e Güven. Değişkenlerden silinir.
 */
object SaveCodec {
    const val VERSION = 5

    fun encode(state: WorldState, savedAtMillis: Long): String = buildJsonObject {
        put("v", VERSION)
        put("savedAt", savedAtMillis)
        put("seed", state.seed)
        put("rng", state.rngState)
        put("name", state.playerName)
        put("mode", state.mode.name)
        put("scene", state.sceneId)
        put("day", state.day)
        put("ended", state.ended)
        putJsonArray("flags") { state.flags.sorted().forEach { add(it) } }
        putIntMap("vars", state.vars)
        putIntMap("rep", state.reputation)
        putJsonObject("morality") {
            put("merhamet", state.morality.mercy)
            put("duzen", state.morality.order)
            put("insanlik", state.morality.humanity)
        }
        putJsonObject("player") {
            val p = state.player
            put("level", p.level)
            put("xp", p.xp)
            put("free", p.freePoints)
            put("hp", p.hp)
            put("mp", p.mp)
            putJsonObject("stats") { Stat.entries.forEach { put(it.key, p.stats[it]) } }
            putJsonArray("titles") { p.titles.forEach { add(it) } }
            putIntMap("affinity", p.affinity.values.mapKeys { it.key.key })
            p.classId?.let { put("class", it) }
            put("grade", p.unlockedGrade.name)
            putJsonArray("skills") {
                p.skills.forEach { s -> addJsonObject { put("id", s.id); put("lv", s.level); put("xp", s.xp) } }
            }
            putIntMap("inv", p.inventory)
            put("credits", p.credits)
            put("crystals", p.essenceCrystals)
            p.profession?.let { pr -> putJsonObject("prof") { put("id", pr.id); put("lv", pr.level); put("xp", pr.xp) } }
            putIntMap("insight", p.essenceInsight)
            putJsonArray("essences") { p.essences.forEach { add(it) } }
            p.path?.let { put("path", it) }
            putJsonArray("traits") { p.traits.forEach { add(it) } }
            putIntMap("army", p.army)
        }
        putJsonArray("history") {
            state.history.forEach { h ->
                addJsonObject {
                    put("s", h.sceneId); put("c", h.choiceId); h.focus?.let { put("f", it) }
                    // Seçim anında görünen parçalar (isteğe bağlı anahtarlar; yoksa "bilinmiyor").
                    h.shown?.let { sh ->
                        putJsonArray("p") { sh.paragraphs.forEach { add(it) } }
                        putJsonArray("i") { sh.insights.forEach { add(it) } }
                        putJsonArray("n") { sh.notices.forEach { add(it) } }
                    }
                }
            }
        }
        putJsonObject("claims") { state.firstClaims.toSortedMap().forEach { (k, v) -> put(k, v) } }
        putJsonArray("prompts") {
            state.prompts.forEach { pr ->
                addJsonObject {
                    put("k", pr.kind.key)
                    putJsonArray("o") { pr.options.forEach { add(it) } }
                    pr.subject?.let { put("s", it) }
                }
            }
        }
        state.daily?.let { d ->
            putJsonObject("daily") {
                put("t", d.templateId); put("day", d.day); put("p", d.progress); put("n", d.steps); put("done", d.completed)
            }
        }
        put("streak", state.dailyStreak)
        putJsonArray("returns") { state.returnStack.forEach { add(it) } }
        put("penalty", state.penaltyPending)
        putJsonArray("tabs") { state.unlockedTabs.sorted().forEach { add(it) } }
        state.combat?.let { put("combat", encodeCombat(it)) }
        putJsonObject("memory") {
            state.enemyMemory.toSortedMap().forEach { (k, m) -> putJsonObject(k) { put("f", m.fled); put("s", m.spared) } }
        }
        putJsonArray("second") { state.secondChances.sortedBy { it.ordinal }.forEach { add(it.name) } }
        put("dead", state.dead)
        // ---- Aşama 4 ----
        state.region?.let { put("region", it) }
        putJsonObject("regions") {
            state.regions.toSortedMap().forEach { (id, r) ->
                putJsonObject(id) {
                    put("danger", r.danger); put("control", r.control)
                    putJsonArray("gates") {
                        r.gates.forEach { g ->
                            addJsonObject {
                                put("uid", g.uid); put("grade", g.grade.name); put("open", g.openedDay); put("due", g.deadline)
                                putJsonArray("enemies") { g.enemies.forEach { add(it) } }
                            }
                        }
                    }
                }
            }
        }
        putJsonArray("seeds") {
            state.seeds.forEach { sd ->
                addJsonObject {
                    put("e", sd.eventId); put("d", sd.dueDay); sd.condition?.let { put("c", it) }; sd.npc?.let { put("n", it) }
                    sd.origin?.let { put("o", it) }; sd.reminder?.let { put("r", encodeLText(it)) }
                }
            }
        }
        putJsonObject("dayState") {
            val d = state.dayState
            put("left", d.slotsLeft); put("total", d.slotsTotal); put("gate", d.nextGateUid)
            putJsonArray("hand") { d.hand.forEach { add(it) } }
            d.currentEvent?.let { put("event", it) }
            putJsonArray("seen") { d.seen.sorted().forEach { add(it) } }
            putJsonArray("tension") { d.recentTension.forEach { add(it) } }
            putJsonArray("tags") { d.recentTags.forEach { add(it) } }
            if (d.forcedLock) put("lock", true)
            d.reminder?.let { put("rem", encodeLText(it)) }
        }
        // v5: bölüm yapısı
        put("chapter", state.chapter)
        put("phase", state.chapterPhase.key)
        state.mission?.let { m ->
            putJsonObject("mission") {
                put("k", m.kind.key); put("r", m.region); put("d", m.startDay); put("var", m.variant)
                putJsonArray("q") { m.queue.forEach { add(it) } }
            }
        }
        putJsonObject("quests") { state.quests.toSortedMap().forEach { (k, v) -> put(k, v.key) } }
        put("attention", state.attention)
        put("corruption", state.corruption)
        put("publicLevel", state.publicLevel)
        putIntMap("legend", state.legend)
        // ---- Aşama 5 ----
        putJsonObject("npcs") {
            state.npcs.toSortedMap().forEach { (id, n) ->
                putJsonObject(id) {
                    put("st", n.status.key)
                    putJsonObject("rel") { put("g", n.relation.trust); put("s", n.relation.respect); put("k", n.relation.fear); put("b", n.relation.bond) }
                    put("lv", n.level); put("pr", n.progress)
                    n.faction?.let { put("f", it) }
                    put("comp", n.companion); put("known", n.known)
                    putJsonArray("mem") { n.memories.forEach { m -> addJsonObject { put("id", m.id); put("d", m.day); put("w", m.weight) } } }
                    n.goal?.let { put("goal", it) }
                    put("gp", n.goalProgress)
                    putJsonArray("done") { n.doneGoals.sorted().forEach { add(it) } }
                    putJsonArray("marks") { n.marks.sorted().forEach { add(it) } }
                    putJsonArray("traits") { n.traits.forEach { add(it) } }
                    put("contact", n.lastContactDay); put("power", n.lastPowerDay)
                }
            }
        }
        putJsonArray("hunters") {
            state.hunters.forEach { h -> addJsonObject { put("u", h.uid); put("f", h.first); put("l", h.last); put("lv", h.level); put("p", h.progress); put("r", h.rate) } }
        }
        putJsonArray("knowledge") { state.knowledge.forEach { add(it) } }
        state.focusNpc?.let { put("focus", it) }
        // v4: kronik (Aşama 7)
        putJsonArray("chronicle") {
            state.chronicle.forEach { c -> addJsonObject { put("d", c.day); put("e", c.event); put("s", c.scene); put("c", c.choice); put("w", c.weight) } }
        }
    }.toString()

    private fun encodeLText(t: LText) = buildJsonObject { put("tr", t.tr); put("en", t.en) }

    private fun decodeLText(e: JsonElement?): LText? =
        (e as? JsonObject)?.let { LText(it.string("tr") ?: "", it.string("en") ?: "") }

    private fun encodeStatuses(list: List<StatusInstance>) = JsonArray(
        list.map { st -> buildJsonObject { put("e", st.effect); put("t", st.turns); put("p", st.power); put("f", st.fresh) } },
    )

    private fun decodeStatuses(e: JsonElement?): List<StatusInstance> =
        (e as? JsonArray)?.mapNotNull { x ->
            val o = x.jsonObject
            o.string("e")?.let { StatusInstance(it, o.int("t") ?: 1, o.int("p") ?: 0, o.bool("f")) }
        } ?: emptyList()

    private fun encodeCombat(c: CombatState) = buildJsonObject {
        putJsonObject("spec") {
            putJsonArray("enemies") { c.spec.enemies.forEach { add(it) } }
            putJsonArray("env") { c.spec.environment.forEach { add(it) } }
            put("win", c.spec.win)
            c.spec.lose?.let { put("lose", it) }
            c.spec.flee?.let { put("flee", it) }
        }
        putJsonArray("enemies") {
            c.enemies.forEach { e ->
                addJsonObject {
                    put("uid", e.uid); put("id", e.id); put("hp", e.hp); put("max", e.maxHp); put("lv", e.level)
                    putJsonObject("stats") { Stat.entries.forEach { put(it.key, e.stats[it]) } }
                    put("st", encodeStatuses(e.statuses))
                    put("phase", e.phase)
                    putIntMap("cd", e.cooldowns)
                    put("an", e.analyzed); put("guard", e.guarding); put("gone", e.gone); put("fled", e.fled)
                    putJsonArray("extra") { e.extraAttacks.forEach { add(it) } }
                }
            }
        }
        put("round", c.round); put("stamina", c.stamina); put("maxStamina", c.maxStamina)
        put("stance", c.stance.key); put("effort", c.effort)
        put("pst", encodeStatuses(c.playerStatuses))
        putIntMap("cd", c.cooldowns)
        put("def", c.defending); put("minor", c.minorUsed); put("extra", c.extraActions)
        putJsonArray("usedEnv") { c.usedEnvironment.sorted().forEach { add(it) } }
        putJsonArray("log") {
            c.log.forEach { l -> addJsonObject { put("p", encodeLText(l.prose)); l.numbers?.let { put("n", encodeLText(it)) } } }
        }
        c.pendingExecution?.let { put("exec", it) }
        putJsonArray("struck") { c.struck.sorted().forEach { add(it) } }
        put("low", c.lowestHpPercent); put("kills", c.kills)
        putJsonArray("allies") {
            c.allies.forEach { a ->
                addJsonObject {
                    put("npc", a.npc); put("hp", a.hp); put("max", a.maxHp); put("lv", a.level); put("down", a.down); put("cd", a.cooldown)
                    putJsonObject("stats") { Stat.entries.forEach { put(it.key, a.stats[it]) } }
                }
            }
        }
        put("prot", c.protectedAllies)
    }

    private fun decodeCombat(o: JsonObject): CombatState {
        val spec = o["spec"] as? JsonObject ?: throw SaveFormatException("Savaşta 'spec' yok")
        return CombatState(
            spec = CombatSpec(
                enemies = spec.strings("enemies"),
                environment = spec.strings("env"),
                win = spec.string("win") ?: throw SaveFormatException("Savaşta kazan sahnesi yok"),
                lose = spec.string("lose"),
                flee = spec.string("flee"),
            ),
            enemies = (o["enemies"] as? JsonArray)?.map { x ->
                val e = x.jsonObject
                val st = e["stats"]?.jsonObject
                EnemyState(
                    uid = e.int("uid") ?: 0,
                    id = e.string("id") ?: "",
                    hp = e.int("hp") ?: 0,
                    maxHp = e.int("max") ?: 1,
                    level = e.int("lv") ?: 1,
                    stats = Stats(Stat.entries.associateWith { st?.int(it.key) ?: Stats.BASE_VALUE }),
                    statuses = decodeStatuses(e["st"]),
                    phase = e.int("phase") ?: 0,
                    cooldowns = e.intMap("cd"),
                    analyzed = e.bool("an"),
                    guarding = e.bool("guard"),
                    extraAttacks = e.strings("extra"),
                    gone = e.bool("gone"),
                    fled = e.bool("fled"),
                )
            } ?: emptyList(),
            round = o.int("round") ?: 1,
            stamina = o.int("stamina") ?: 0,
            maxStamina = o.int("maxStamina") ?: 1,
            stance = Stance.fromKey(o.string("stance")),
            effort = o.int("effort") ?: 0,
            playerStatuses = decodeStatuses(o["pst"]),
            cooldowns = o.intMap("cd"),
            defending = o.bool("def"),
            minorUsed = o.bool("minor"),
            extraActions = o.int("extra") ?: 0,
            usedEnvironment = o.strings("usedEnv").toSet(),
            log = (o["log"] as? JsonArray)?.mapNotNull { x ->
                val l = x.jsonObject
                decodeLText(l["p"])?.let { LogEntry(it, decodeLText(l["n"])) }
            } ?: emptyList(),
            pendingExecution = o.int("exec"),
            struck = (o["struck"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.intOrNull }?.toSet() ?: emptySet(),
            lowestHpPercent = o.int("low") ?: 100,
            kills = o.int("kills") ?: 0,
            allies = (o["allies"] as? JsonArray)?.mapNotNull { x ->
                val a = x.jsonObject
                val st = a["stats"]?.jsonObject
                a.string("npc")?.let {
                    AllyState(it, a.int("hp") ?: 1, a.int("max") ?: 1, a.int("lv") ?: 1, Stats(Stat.entries.associateWith { s -> st?.int(s.key) ?: Stats.BASE_VALUE }), a.bool("down"), a.int("cd") ?: 0)
                }
            } ?: emptyList(),
            protectedAllies = o.int("prot") ?: 0,
        )
    }

    fun decode(text: String): SaveData {
        val o = try {
            Json.parseToJsonElement(text).jsonObject
        } catch (e: Exception) {
            throw SaveFormatException("Kayıt okunamadı: ${e.message}")
        }
        val version = o.int("v") ?: throw SaveFormatException("Kayıt sürümü yok")
        if (version > VERSION) throw SaveFormatException("Bu kayıt daha yeni bir oyun sürümüyle yapılmış (v$version)")

        val p = o["player"]?.jsonObject ?: JsonObject(emptyMap())
        val statsObj = p["stats"]?.jsonObject
        val stats = Stats(Stat.entries.associateWith { statsObj?.int(it.key) ?: Stats.BASE_VALUE })
        val level = p.int("level") ?: 1

        var vars = o.intMap("vars")
        var affinity = AffinityVector(
            p.intMap("affinity").mapNotNull { (k, v) -> Affinity.fromKey(k)?.let { it to v } }.toMap(),
        )
        if (version < 2) {
            // v1 → v2: eğilim değişkenleri vektöre taşınır.
            Affinity.LEGACY_VARS.forEach { (key, a) -> vars[key]?.let { affinity = affinity.plus(a, it) } }
            vars = vars - Affinity.LEGACY_VARS.keys
        }
        // v2 → v3: tek sayılı ilişki değişkenleri dört eksene taşınır (NPC'nin kalanı içerikten kurulur).
        var npcs = decodeNpcs(o["npcs"] as? JsonObject)
        if (version < 3) {
            val legacy = vars.filterKeys { it.startsWith(LEGACY_RELATION_PREFIX) }
            legacy.forEach { (key, v) ->
                val id = LEGACY_RELATION_ALIASES[key] ?: key.removePrefix(LEGACY_RELATION_PREFIX)
                val cur = npcs[id] ?: NpcState(id)
                npcs = npcs + (id to cur.copy(known = true, relation = cur.relation.shift(RelAxis.TRUST, v).shift(RelAxis.BOND, v / 2)))
            }
            vars = vars - legacy.keys
        }

        val defaults = PlayerState(level = level, stats = stats)
        val player = defaults.copy(
            xp = p.long("xp") ?: 0,
            freePoints = p.int("free") ?: 0,
            hp = p.int("hp") ?: defaults.maxHp,
            mp = p.int("mp") ?: defaults.maxMp,
            titles = p.strings("titles"),
            affinity = affinity,
            classId = p.string("class"),
            // Eski kayıtta kademe kapısı yok: oyuncu hangi kademedeyse o kademe açıktır.
            unlockedGrade = Grade.fromKey(p.string("grade")) ?: Grade.forLevel(level),
            skills = (p["skills"] as? JsonArray)?.mapNotNull { e ->
                val s = e.jsonObject
                s.string("id")?.let { SkillState(it, s.int("lv") ?: 1, s.int("xp") ?: 0) }
            } ?: emptyList(),
            inventory = p.intMap("inv"),
            credits = p.int("credits") ?: 0,
            essenceCrystals = p.int("crystals") ?: 0,
            profession = p["prof"]?.jsonObject?.let { pr -> pr.string("id")?.let { ProfessionState(it, pr.int("lv") ?: 1, pr.int("xp") ?: 0) } },
            essenceInsight = p.intMap("insight"),
            essences = p.strings("essences"),
            path = p.string("path"),
            traits = p.strings("traits"),
            army = p.intMap("army"),
        )
        val morality = o["morality"]?.jsonObject
        val state = WorldState(
            seed = o.long("seed") ?: 0,
            rngState = o.long("rng") ?: o.long("seed") ?: 0,
            playerName = o.string("name") ?: "?",
            mode = runCatching { GameMode.valueOf(o.string("mode") ?: "") }.getOrDefault(GameMode.NORMAL),
            sceneId = o.string("scene") ?: throw SaveFormatException("Kayıtta sahne yok"),
            day = o.int("day") ?: 0,
            player = player,
            flags = o.strings("flags").toSet(),
            vars = vars,
            reputation = o.intMap("rep"),
            morality = Morality(
                mercy = morality?.int("merhamet") ?: 0,
                order = morality?.int("duzen") ?: 0,
                humanity = morality?.int("insanlik") ?: 0,
            ),
            history = (o["history"] as? JsonArray)?.mapNotNull { e ->
                val h = e.jsonObject
                val s = h.string("s")
                val c = h.string("c")
                fun ints(key: String) = (h[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }
                // "p" yoksa (bu alandan önceki kayıt) görünen parçalar bilinmiyor: geçmiş şimdiki duruma göre çizilir.
                val shown = ints("p")?.let { com.yukselis.engine.core.ShownParts(it, ints("i") ?: emptyList(), ints("n") ?: emptyList()) }
                if (s != null && c != null) HistoryEntry(s, c, h.string("f"), shown) else null
            } ?: emptyList(),
            ended = o.bool("ended"),
            firstClaims = (o["claims"] as? JsonObject)?.mapNotNull { (k, v) -> v.jsonPrimitive.contentOrNull?.let { k to it } }?.toMap() ?: emptyMap(),
            prompts = (o["prompts"] as? JsonArray)?.mapNotNull { e ->
                val pr = e.jsonObject
                PromptKind.fromKey(pr.string("k"))?.let { SystemPrompt(it, pr.strings("o"), pr.string("s")) }
            } ?: emptyList(),
            daily = (o["daily"] as? JsonObject)?.let { d ->
                d.string("t")?.let { DailyQuest(it, d.int("day") ?: 0, d.int("p") ?: 0, d.int("n") ?: 1, d.bool("done")) }
            },
            dailyStreak = o.int("streak") ?: 0,
            returnStack = o.strings("returns"),
            penaltyPending = o.bool("penalty"),
            combat = (o["combat"] as? JsonObject)?.let { decodeCombat(it) },
            enemyMemory = (o["memory"] as? JsonObject)?.mapNotNull { (k, v) ->
                (v as? JsonObject)?.let { m -> k to EnemyMemory(m.int("f") ?: 0, m.int("s") ?: 0) }
            }?.toMap() ?: emptyMap(),
            secondChances = o.strings("second").mapNotNull { Grade.fromKey(it) }.toSet(),
            dead = o.bool("dead"),
            region = o.string("region"),
            regions = (o["regions"] as? JsonObject)?.mapNotNull { (id, v) ->
                val r = v as? JsonObject ?: return@mapNotNull null
                id to RegionState(
                    id = id,
                    danger = r.int("danger") ?: 0,
                    control = r.string("control") ?: "canavar",
                    gates = (r["gates"] as? JsonArray)?.mapNotNull { x ->
                        val g = x.jsonObject
                        Gate(
                            uid = g.int("uid") ?: return@mapNotNull null,
                            grade = Grade.fromKey(g.string("grade")) ?: Grade.F,
                            enemies = g.strings("enemies"),
                            openedDay = g.int("open") ?: 0,
                            deadline = g.int("due") ?: 0,
                        )
                    } ?: emptyList(),
                )
            }?.toMap() ?: emptyMap(),
            seeds = (o["seeds"] as? JsonArray)?.mapNotNull { x ->
                val sd = x.jsonObject
                sd.string("e")?.let { Seed(it, sd.int("d") ?: 0, sd.string("c"), sd.string("n"), sd.string("o"), decodeLText(sd["r"])) }
            } ?: emptyList(),
            dayState = (o["dayState"] as? JsonObject)?.let { d ->
                DayState(
                    slotsLeft = d.int("left") ?: 0,
                    slotsTotal = d.int("total") ?: 0,
                    hand = d.strings("hand"),
                    currentEvent = d.string("event"),
                    seen = d.strings("seen").toSet(),
                    recentTension = (d["tension"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.intOrNull } ?: emptyList(),
                    recentTags = d.strings("tags"),
                    nextGateUid = d.int("gate") ?: 1,
                    forcedLock = (d["lock"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    reminder = decodeLText(d["rem"]),
                )
            } ?: DayState(),
            // v4 ve öncesi: bölüm 0 kalır; StoryEngine.sanitize günden ve görülen olaylardan bölümü kurar.
            chapter = o.int("chapter") ?: 0,
            chapterPhase = com.yukselis.engine.world.ChapterPhase.fromKey(o.string("phase")) ?: com.yukselis.engine.world.ChapterPhase.BRIEF,
            mission = (o["mission"] as? JsonObject)?.let { m ->
                val kind = com.yukselis.engine.world.MissionKind.fromKey(m.string("k")) ?: return@let null
                com.yukselis.engine.world.Mission(kind, m.string("r") ?: return@let null, m.strings("q"), m.int("d") ?: 0, m.int("var") ?: 0)
            },
            quests = (o["quests"] as? JsonObject)?.mapNotNull { (k, v) -> QuestStatus.fromKey(v.jsonPrimitive.contentOrNull)?.let { k to it } }?.toMap() ?: emptyMap(),
            attention = o.int("attention") ?: 0,
            corruption = o.int("corruption") ?: 0,
            publicLevel = o.int("publicLevel") ?: level,
            legend = o.intMap("legend"),
            npcs = npcs,
            hunters = (o["hunters"] as? JsonArray)?.mapNotNull { x ->
                val h = x.jsonObject
                Hunter(h.int("u") ?: return@mapNotNull null, h.int("f") ?: 0, h.int("l") ?: 0, h.int("lv") ?: 1, h.int("p") ?: 0, (h["r"] as? JsonPrimitive)?.doubleOrNull ?: 1.0)
            } ?: emptyList(),
            knowledge = o.strings("knowledge"),
            focusNpc = o.string("focus"),
            // v3 ve öncesinde kronik yok: boş başlar.
            chronicle = (o["chronicle"] as? JsonArray)?.mapNotNull { x ->
                val c = x.jsonObject
                com.yukselis.engine.core.ChronicleEntry(
                    c.int("d") ?: 0, c.string("e") ?: return@mapNotNull null, c.string("s") ?: return@mapNotNull null,
                    c.string("c") ?: return@mapNotNull null, c.int("w") ?: 0,
                )
            } ?: emptyList(),
            // Sekme kaydı olmayan eski kayıtlarda sahip olunanlara göre açılır.
            unlockedTabs = if (o["tabs"] is JsonArray) {
                o.strings("tabs").toSet()
            } else {
                buildSet {
                    if (player.skills.isNotEmpty()) add(WorldState.TAB_SKILLS)
                    if (player.inventory.isNotEmpty() || player.credits > 0 || player.profession != null) add(WorldState.TAB_BAG)
                }
            },
        )
        return SaveData(state, o.long("savedAt") ?: 0)
    }

    private fun decodeNpcs(o: JsonObject?): Map<String, NpcState> =
        o?.mapNotNull { (id, v) ->
            val n = v as? JsonObject ?: return@mapNotNull null
            val rel = n["rel"] as? JsonObject
            id to NpcState(
                id = id,
                status = NpcStatus.fromKey(n.string("st")),
                relation = Relation(rel?.int("g") ?: 0, rel?.int("s") ?: 0, rel?.int("k") ?: 0, rel?.int("b") ?: 0),
                level = n.int("lv") ?: 0,
                progress = n.int("pr") ?: 0,
                faction = n.string("f"),
                companion = n.bool("comp"),
                known = n.bool("known"),
                memories = (n["mem"] as? JsonArray)?.mapNotNull { x ->
                    val m = x.jsonObject
                    m.string("id")?.let { Memory(it, m.int("d") ?: 0, m.int("w") ?: 0) }
                } ?: emptyList(),
                goal = n.string("goal"),
                goalProgress = n.int("gp") ?: 0,
                doneGoals = n.strings("done").toSet(),
                marks = n.strings("marks").toSet(),
                traits = n.strings("traits"),
                lastContactDay = n.int("contact") ?: 0,
                lastPowerDay = n.int("power") ?: -100,
            )
        }?.toMap() ?: emptyMap()

    private const val LEGACY_RELATION_PREFIX = "iliski_"
    private val LEGACY_RELATION_ALIASES = mapOf("iliski_deniz_guven" to "deniz_arman")

    private fun JsonObjectBuilder.putIntMap(key: String, map: Map<String, Int>) =
        putJsonObject(key) { map.toSortedMap().forEach { (k, v) -> put(k, v) } }

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: false
    private fun JsonObject.strings(key: String): List<String> =
        (this[key] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
    private fun JsonObject.intMap(key: String): Map<String, Int> =
        (this[key] as? JsonObject)?.mapNotNull { (k, v) -> v.jsonPrimitive.intOrNull?.let { k to it } }?.toMap() ?: emptyMap()
}
