package com.yukselis.engine.content

import com.yukselis.engine.story.Content
import java.io.File

/**
 * İçeriğin nereden okunduğunu soyutlar: testlerde ve doğrulayıcıda klasör, Android'de assets.
 * Yerleşim: names.yaml, titles.yaml, system.yaml, classes.yaml, skills.yaml, items.yaml,
 * professions.yaml, essences.yaml, daily.yaml, enemies.yaml, awakenings.yaml, story/<dosya>.yaml
 */
interface ContentSource {
    fun read(path: String): String
    fun list(dir: String): List<String>

    /** Dosya yoksa null. */
    fun readOrNull(path: String): String? = runCatching { read(path) }.getOrNull()
}

class DirectoryContentSource(private val root: File) : ContentSource {
    override fun read(path: String): String = File(root, path).readText(Charsets.UTF_8)
    override fun list(dir: String): List<String> = File(root, dir).list()?.toList() ?: emptyList()
    override fun readOrNull(path: String): String? = File(root, path).takeIf { it.isFile }?.readText(Charsets.UTF_8)
}

object ContentLoader {
    const val NAMES = "names.yaml"
    const val TITLES = "titles.yaml"
    const val STORY_DIR = "story"
    const val EVENTS_DIR = "events"
    const val NPCS_DIR = "npcs"

    /** Zorunlu olmayan sistem dosyaları; yoksa ilgili mekanik boş kalır. */
    val SYSTEM_FILES = listOf(
        ContentParser.SYSTEM, ContentParser.CLASSES, ContentParser.SKILLS, ContentParser.ITEMS,
        ContentParser.PROFESSIONS, ContentParser.ESSENCES, ContentParser.DAILY, ContentParser.ENEMIES, ContentParser.AWAKENINGS,
        ContentParser.REGIONS, ContentParser.FACTIONS, ContentParser.FEATS, ContentParser.QUESTS, ContentParser.FLAGS,
        ContentParser.TRAITS, ContentParser.KNOWLEDGE, ContentParser.ARMY, ContentParser.RANKING,
        ContentParser.ENDINGS, ContentParser.TOWER, ContentParser.CHAPTERS,
    )

    /**
     * Kayıt dosyaları (bayraklar, görevler, bilgiler, başarılar) parçalanabilir: `flags.yaml` + `flags/` klasöründeki parçalar.
     * Parçaların üst düzey eşlemleri (ör. `bayraklar`) birleştirilir; aynı kimlik iki kez tanımlanırsa hata.
     */
    val MERGEABLE = setOf(
        ContentParser.FLAGS, ContentParser.QUESTS, ContentParser.KNOWLEDGE, ContentParser.FEATS,
        // Aşama 7: paralel içerik partileri kendi düşman ve eşya parçalarını yazar (`enemies/`, `items/`).
        ContentParser.ENEMIES, ContentParser.ITEMS, ContentParser.AWAKENINGS,
    )

    /** Unvanlar düz bir eşlemdir (üst düzey anahtar = unvan kimliği); `titles/` parçaları da birleşir. */
    private fun mergedTitlesObject(source: ContentSource): kotlinx.serialization.json.JsonObject {
        val main = source.read(TITLES)
        val parts = source.list("titles").filter { it.endsWith(".yaml") }.sorted()
        if (parts.isEmpty()) return YamlTree.parseObject(main, TITLES)
        val merged = linkedMapOf<String, kotlinx.serialization.json.JsonElement>()
        (listOf(TITLES to main) + parts.map { "titles/$it".let { path -> path to source.read(path) } }).forEach { (path, text) ->
            YamlTree.parseObject(text, path).forEach { (k, v) ->
                if (k in merged) throw ContentFormatException("$path: '$k' iki kez tanımlı")
                merged[k] = v
            }
        }
        return kotlinx.serialization.json.JsonObject(merged)
    }

    private fun mergedFileObject(source: ContentSource, name: String): kotlinx.serialization.json.JsonObject? {
        val main = source.readOrNull(name)
        if (name !in MERGEABLE) return main?.let { YamlTree.parseObject(it, name) }
        val dir = name.removeSuffix(".yaml")
        // (yol, metin) çiftleri: sözdizimi hatası hangi parçada olduğunu söyler.
        val parts = listOfNotNull(main?.let { name to it }) +
            source.list(dir).filter { it.endsWith(".yaml") }.sorted().map { "$dir/$it".let { path -> path to source.read(path) } }
        if (parts.isEmpty()) return null
        if (parts.size == 1) return parts.first().let { (path, text) -> YamlTree.parseObject(text, path) }
        val merged = mutableMapOf<String, MutableMap<String, kotlinx.serialization.json.JsonElement>>()
        parts.forEach { (path, text) ->
            YamlTree.parseObject(text, path).forEach { (top, v) ->
                val group = merged.getOrPut(top) { linkedMapOf() }
                val obj = v as? kotlinx.serialization.json.JsonObject
                    ?: throw ContentFormatException("$path: parçalanmış dosyada '$top' bir eşlem olmalı (liste birleştirilemez)")
                obj.forEach { (k, x) ->
                    if (k in group) throw ContentFormatException("$path: '$k' iki kez tanımlı")
                    group[k] = x
                }
            }
        }
        return kotlinx.serialization.json.JsonObject(merged.mapValues { kotlinx.serialization.json.JsonObject(it.value) })
    }

    /** Tüm YAML kaynaklarını (paralel olarak) [ContentBundle] ağaçlarına çevirir. */
    fun loadBundle(source: ContentSource): ContentBundle {
        // (yol, metin) çiftleri: hata iletisi dosyayı adıyla söyler (ör. `events/40_ana_yay.yaml`).
        fun texts(dir: String): List<Pair<String, String>> =
            source.list(dir).filter { it.endsWith(".yaml") }.sorted().map { "$dir/$it".let { path -> path to source.read(path) } }
        val storyTexts = texts(STORY_DIR)
        val eventTexts = texts(EVENTS_DIR)
        val npcTexts = texts(NPCS_DIR)
        // Üç klasör tek seferde paralel ayrıştırılır.
        val trees = ContentParser.parallelMap(storyTexts + eventTexts + npcTexts) { (path, text) -> YamlTree.parseObject(text, path) }
        val stories = trees.subList(0, storyTexts.size)
        val events = trees.subList(storyTexts.size, storyTexts.size + eventTexts.size)
        val npcs = trees.subList(storyTexts.size + eventTexts.size, trees.size)
        val names = YamlTree.parseObject(source.read(NAMES), NAMES)
        val titles = mergedTitlesObject(source)
        val files = SYSTEM_FILES.mapNotNull { name -> mergedFileObject(source, name)?.let { name to it } }.toMap()
        return ContentBundle(
            stories, names, titles, files, events, npcs,
            storyNames = storyTexts.map { it.first }, eventNames = eventTexts.map { it.first }, npcNames = npcTexts.map { it.first },
        )
    }

    fun load(source: ContentSource): Content = ContentParser.loadTrees(loadBundle(source))

    /** Önceden derlenmiş ikili önbellekten (`content.bin`) doğrudan [Content] kurar. */
    fun loadFromCache(input: java.io.InputStream): Content = ContentParser.loadTrees(ContentCache.read(input))
}
