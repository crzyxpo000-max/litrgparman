package com.yukselis.engine

import com.yukselis.engine.content.ContentCache
import com.yukselis.engine.content.ContentFormatException
import com.yukselis.engine.content.ContentLoader
import com.yukselis.engine.content.ContentParser
import com.yukselis.engine.content.ContentSource
import com.yukselis.engine.content.ContentValidator
import com.yukselis.engine.story.Condition
import com.yukselis.engine.story.Content
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * İçerik yükleme ve doğrulama: biçim hataları yer bilgisiyle [ContentFormatException] olur, sessizce yutulan yazım
 * hataları (bilinmeyen anahtar, okunamayan sayı/mantık değeri) reddedilir, ham saklanan koşulların başvuruları denetlenir.
 */
class IcerikBicimTest {

    private class MapSource(private val files: Map<String, String>) : ContentSource {
        override fun read(path: String): String = files[path] ?: throw java.io.FileNotFoundException(path)
        override fun list(dir: String): List<String> = files.keys.filter { it.startsWith("$dir/") }.map { it.removePrefix("$dir/") }
    }

    /** Küçük ama geçerli bir içerik; parçalar testte değiştirilir. */
    private fun files(
        choiceExtra: String = "",
        sceneExtra: String = "",
        paragraph: String = """{ tr: "a", en: "a" }""",
        eventExtra: String = "",
        more: Map<String, String> = emptyMap(),
    ): Map<String, String> = mapOf(
        "names.yaml" to "{}\n",
        "titles.yaml" to "{}\n",
        "story/01_giris.yaml" to """
            |baslangic: s1
            |sahneler:
            |  - id: s1
            |    paragraflar:
            |      - $paragraph
            |$sceneExtra
            |    secenekler:
            |      - id: c1
            |        etiket: { tr: "x", en: "x" }
            |        sonraki: s2
            |$choiceExtra
            |  - id: s2
            |    son: true
            |    paragraflar:
            |      - { tr: "b", en: "b" }
            |""".trimMargin(),
        "events/40_ana_yay.yaml" to """
            |olaylar:
            |  - id: e1
            |    konum: us
            |    kart: { tr: "k", en: "k" }
            |$eventExtra
            |    sahneler:
            |      - id: e1_1
            |        paragraflar:
            |          - { tr: "p", en: "p" }
            |        secenekler:
            |          - { id: d, etiket: { tr: "x", en: "x" }, sonraki: "@akis" }
            |""".trimMargin(),
    ) + more

    private fun load(files: Map<String, String>): Content = ContentLoader.load(MapSource(files))

    private fun formatError(files: Map<String, String>): String = try {
        load(files)
        fail("ContentFormatException bekleniyordu")
        ""
    } catch (e: ContentFormatException) {
        e.message ?: ""
    }

    private fun assertHas(text: String, vararg parts: String) =
        parts.forEach { assertTrue("'$it' bekleniyordu: $text", it in text) }

    private fun assertProblem(problems: List<String>, vararg parts: String) =
        assertTrue("${parts.toList()} içeren sorun bekleniyordu: $problems", problems.any { p -> parts.all { it in p } })

    @Test
    fun `temel icerik yuklenir`() {
        val c = load(files())
        assertEquals("s1", c.startScene)
        assertTrue("e1" in c.events)
    }

    // ---------------------------------------------------------------- 1: hiç çalışmayan başvuru denetimleri

    @Test
    fun `tohum kosulundaki tanimsiz NPC ve esya dogrulamada yakalanir`() {
        val c = load(files(choiceExtra = """
            |        etkiler:
            |          - tohum: { olay: e1, gecikme: 2, kosul: { npc_hayatta: yok_npc, esya: { yok_esya: 1 } } }
            |""".trimMargin()))
        val problems = ContentValidator.validate(c)
        assertProblem(problems, "sahne s1 seçenek c1", "tohum.kosul", "tanımsız NPC 'yok_npc'")
        assertProblem(problems, "sahne s1 seçenek c1", "tohum.kosul", "tanımsız eşya 'yok_esya'")
    }

    @Test
    fun `gecerli tohum kosulu sorun cikarmaz ve bayragi okunmus sayilir`() {
        val c = load(files(choiceExtra = """
            |        etkiler:
            |          - tohum: { olay: e1, gecikme: { min: 1, max: 2 }, kosul: { bayrak: tohum_bayragi, seviye_min: 2 } }
            |""".trimMargin()))
        assertTrue(ContentValidator.validate(c).none { "tohum.kosul" in it })
        assertTrue("tohum_bayragi" in com.yukselis.engine.content.flagUsage(c).read)
    }

    @Test
    fun `bildirim kosulundaki tanimsiz bolge yakalanir`() {
        val c = load(files(sceneExtra = """
            |    bildirimler:
            |      - tur: sistem
            |        baslik: { tr: "b", en: "b" }
            |        kosul: { bolge: yok_bolge }
            |""".trimMargin()))
        assertProblem(ContentValidator.validate(c), "sahne s1 bildirim 1", "tanımsız bölge 'yok_bolge'")
    }

    @Test
    fun `uyanis satir kosulundaki tanimsiz gorev yakalanir`() {
        val c = load(files(more = mapOf("awakenings.yaml" to """
            |uyanislar:
            |  u1:
            |    baslik: { tr: "u", en: "u" }
            |    kosul: { seviye_min: 1 }
            |    satirlar:
            |      - { tr: "duz", en: "plain" }
            |      - metin: { tr: "kosullu", en: "conditional" }
            |        kosul: { gorev: { yok_gorev: tamam } }
            |""".trimMargin())))
        assertProblem(ContentValidator.validate(c), "uyanış u1 satır 2", "tanımsız görev 'yok_gorev'")
    }

    // ---------------------------------------------------------------- 2: biçim hataları yer bilgisiyle

    @Test
    fun `esleme yerine metin yazilan kosul sahne ve dosya adiyla reddedilir`() {
        val msg = formatError(files(choiceExtra = "        goster: \"x\"\n"))
        assertHas(msg, "story/01_giris.yaml", "sahne s1 seçenek c1", "'goster'", "eşlem")
    }

    @Test
    fun `esleme yerine metin yazilan etki sahne ve dosya adiyla reddedilir`() {
        val msg = formatError(files(choiceExtra = "        etkiler: [bayrak]\n"))
        assertHas(msg, "story/01_giris.yaml", "sahne s1 seçenek c1", "eşlem")
    }

    @Test
    fun `liste yerine metin yazilan etkiler reddedilir`() {
        val msg = formatError(files(choiceExtra = "        etkiler: bayrak\n"))
        assertHas(msg, "sahne s1 seçenek c1", "'etkiler'", "liste")
    }

    @Test
    fun `olay kosulu metinse olay ve dosya adiyla reddedilir`() {
        val msg = formatError(files(eventExtra = "    kosul: \"x\"\n"))
        assertHas(msg, "events/40_ana_yay.yaml", "olay e1", "'kosul'")
    }

    @Test
    fun `kosul icindeki yanlis bicim anahtariyla bildirilir`() {
        val msg = formatError(files(choiceExtra = "        gerekli: { stat: 5 }\n"))
        assertHas(msg, "sahne s1 seçenek c1", "'gerekli'", "koşul 'stat'")
        val unknown = formatError(files(choiceExtra = "        gerekli: { bayrakk: a }\n"))
        assertHas(unknown, "sahne s1 seçenek c1", "koşul 'bayrakk'", "bilinmeyen koşul")
    }

    @Test
    fun `sistem dosyasindaki bicim hatasi dosya ve kimlikle bildirilir`() {
        val msg = formatError(files(more = mapOf("regions.yaml" to "bolgeler:\n  orman: \"x\"\n")))
        assertHas(msg, "regions.yaml", "bolgeler.orman", "eşlem")
    }

    // ---------------------------------------------------------------- 3: sözdizimi hatası dosyayı adıyla söyler

    @Test
    fun `YAML sozdizimi hatasi olay dosyasinin adini verir`() {
        val msg = formatError(files() + ("events/50_bozuk.yaml" to "olaylar:\n  - id: [\n"))
        assertHas(msg, "events/50_bozuk.yaml")
    }

    @Test
    fun `YAML sozdizimi hatasi hikaye NPC ve parca dosyalarinin adini verir`() {
        assertHas(formatError(files() + ("story/02_bozuk.yaml" to "sahneler: [\n")), "story/02_bozuk.yaml")
        assertHas(formatError(files() + ("npcs/bozuk_npc.yaml" to "id: {\n")), "npcs/bozuk_npc.yaml")
        val parts = mapOf("flags.yaml" to "bayraklar:\n  a: \"x\"\n", "flags/ek.yaml" to "bayraklar: [\n")
        assertHas(formatError(files(more = parts)), "flags/ek.yaml")
        val titles = mapOf("titles/ek.yaml" to "t1: {\n")
        assertHas(formatError(files(more = titles)), "titles/ek.yaml")
    }

    @Test
    fun `parcada iki kez tanimlanan kimlik parcanin adini verir`() {
        val parts = mapOf("flags.yaml" to "bayraklar:\n  a: \"x\"\n", "flags/ek.yaml" to "bayraklar:\n  a: \"y\"\n")
        assertHas(formatError(files(more = parts)), "flags/ek.yaml", "'a' iki kez")
    }

    // ---------------------------------------------------------------- 4: sessizce yutulan hatalar

    @Test
    fun `kisa bicim paragrafin kosulu korunur`() {
        val c = load(files(paragraph = """{ tr: "a", en: "a", kosul: { bayrak: gizli } }"""))
        assertEquals(Condition.HasFlag("gizli"), c.scenes.getValue("s1").paragraphs.single().condition)
        val long = load(files(paragraph = """{ metin: { tr: "a", en: "a" }, kosul: { bayrak: gizli } }"""))
        assertEquals(Condition.HasFlag("gizli"), long.scenes.getValue("s1").paragraphs.single().condition)
    }

    @Test
    fun `secenekte goster yerine kosul yazilirsa reddedilir`() {
        val msg = formatError(files(choiceExtra = "        kosul: { bayrak: a }\n"))
        assertHas(msg, "story/01_giris.yaml", "sahne s1 seçenek c1", "bilinmeyen anahtar 'kosul'")
    }

    @Test
    fun `sahne olay paragraf ve zarda bilinmeyen anahtar reddedilir`() {
        assertHas(formatError(files(sceneExtra = "    yerr: orman\n")), "sahne s1", "bilinmeyen anahtar 'yerr'")
        assertHas(formatError(files(eventExtra = "    agirlk: 2\n")), "events/40_ana_yay.yaml", "olay e1", "bilinmeyen anahtar 'agirlk'")
        assertHas(formatError(files(paragraph = """{ tr: "a", en: "a", kosull: { bayrak: a } }""")), "sahne s1 paragraf 1", "bilinmeyen anahtar 'kosull'")
        assertHas(formatError(files(paragraph = """{ metin: { tr: "a", en: "a" }, goster: { bayrak: a } }""")), "sahne s1 paragraf 1", "bilinmeyen anahtar 'goster'")
        val dice = formatError(files(choiceExtra = "        zar: { stat: guc, zorluk: 10, basarisz: s2 }\n"))
        assertHas(dice, "sahne s1 seçenek c1 zar", "bilinmeyen anahtar 'basarisz'")
    }

    @Test
    fun `okunamayan mantik degeri varsayilana dusmez`() {
        val msg = formatError(files(sceneExtra = "    son: yes\n"))
        assertHas(msg, "story/01_giris.yaml", "sahne s1", "'son'", "true ya da false")
        assertHas(formatError(files(eventExtra = "    tekrar: evet\n")), "olay e1", "'tekrar'")
    }

    @Test
    fun `okunamayan sayi varsayilana dusmez`() {
        val msg = formatError(files(eventExtra = "    gerilim: \"3.5\"\n"))
        assertHas(msg, "events/40_ana_yay.yaml", "olay e1", "'gerilim'", "tam sayı")
        assertHas(formatError(files(eventExtra = "    agirlik: cok\n")), "olay e1", "'agirlik'")
        assertHas(formatError(files(eventExtra = "    perde: [1, iki]\n")), "olay e1", "perde")
        assertHas(formatError(files(choiceExtra = "        kronik_agirlik: yuksek\n")), "sahne s1 seçenek c1", "'kronik_agirlik'")
    }

    @Test
    fun `dogru yazilan mantik ve sayi degerleri okunur`() {
        val c = load(files(eventExtra = "    gerilim: 3\n    tekrar: true\n    agirlik: 1.5\n    perde: [1, 2]\n    gun: { min: 2 }\n"))
        val e = c.events.getValue("e1")
        assertEquals(3, e.tension)
        assertTrue(e.repeatable)
        assertEquals(1.5, e.weight, 0.0)
        assertEquals(listOf(1, 2), e.acts)
        assertEquals(2, e.dayMin)
    }

    // ---------------------------------------------------------------- 6–7: paralel ayrıştırma ve önbellek

    @Test
    fun `paralel donusum sirayi korur ve hatayi kendi turuyle cikarir`() {
        repeat(3) { assertEquals((1..50).map { it * 2 }, ContentParser.parallelMap((1..50).toList()) { it * 2 }) }
        try {
            ContentParser.parallelMap(listOf(1, 2, 3)) { if (it == 2) throw ContentFormatException("iki") else it }
            fail("hata bekleniyordu")
        } catch (e: ContentFormatException) {
            assertEquals("iki", e.message)
        }
    }

    @Test
    fun `onbellek tekrar eden kisa degerleri paylasir ve agaci aynen geri verir`() {
        val bundle = ContentLoader.loadBundle(MapSource(files(more = mapOf("flags.yaml" to "bayraklar:\n  a: \"ayni metin\"\n  b: \"ayni metin\"\n"))))
        val bytes = ByteArrayOutputStream().also { ContentCache.write(bundle, it) }.toByteArray()
        val back = ContentCache.read(ByteArrayInputStream(bytes))
        assertEquals(bundle.stories, back.stories)
        assertEquals(bundle.events, back.events)
        assertEquals(bundle.files, back.files)
        val flags = back.files.getValue("flags.yaml").getValue("bayraklar") as JsonObject
        assertSame(flags.getValue("a"), flags.getValue("b"))
        val scenes = (back.stories.single().getValue("sahneler") as JsonArray)
        assertEquals(2, scenes.size)
        // Önbellekten kurulan içerik YAML'dan kurulanla aynı sahneleri taşır.
        assertEquals(ContentParser.loadTrees(bundle).scenes.keys, ContentParser.loadTrees(back).scenes.keys)
    }
}
